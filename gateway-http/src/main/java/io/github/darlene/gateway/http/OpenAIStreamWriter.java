package io.github.darlene.gateway.http;


import io.github.darlene.gateway.core.FinishReason;
import io.github.darlene.gateway.core.GatewayException;
import io.github.darlene.gateway.core.StreamEvent;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.function.Consumer;

final class OpenAIStreamWriter implements Consumer<StreamEvent> {

  private final JsonMapper mapper;
  private final String alias;
  private final boolean includeUsage;
  private final long created;
  private final Consumer<String> output;

  private String id = "";
  private StreamEvent.Usage usage;

  OpenAIStreamWriter(JsonMapper mapper, String alias, boolean includeUsage, long created, Consumer<String> output){
    this.mapper = mapper;
    this.alias = alias;
    this.includeUsage = includeUsage;
    this.created = created;
    this.output = output;
  }

  @Override
  public void accept(StreamEvent event){
    switch (event){
      case StreamEvent.Start start -> writeStart(start);
      case StreamEvent.TextDelta(String text) -> writeDelta(mapper.createObjectNode().put("content", text), null);
      case StreamEvent.ToolCallDelta call-> writeToolCall(call);
      case StreamEvent.Usage reported -> usage = reported;
      case StreamEvent.End(FinishReason reason) -> writeEnd(reason);
      case StreamEvent.Failed(GatewayException error) -> writeError(error);
    }
  }


  private void writeStart(StreamEvent.Start start){
    id = start.id();
    writeDelta(mapper.createObjectNode().put("role", "assistant").put("content", ""), null);
  }

  private void writeToolCall(StreamEvent.ToolCallDelta call){
    ObjectNode delta = mapper.createObjectNode();
    ObjectNode json = delta.putArray("tool_calls").addObject();
    json.put("index", call.index());
    if (call.id() != null){
      json.put("id", call.id()).put("type", "function");
    }
    ObjectNode function = json.putObject("function");
    if(call.name() != null){
      function.put("name", call.name());
    }
    function.put("arguments", call.argumentsFragment());
    writeDelta(delta, null);
  }

  private void writeEnd(FinishReason reason){
    writeDelta(mapper.createObjectNode(), toOpenAI(reason));
    if(includeUsage && usage != null){
      writeUsage();
    }
    writeData("[DONE]");
  }

  private void writeUsage(){
    ObjectNode chunk = newChunk();
    chunk.putArray("choices");
    chunk
      .putObject("usage")
      .put("prompt_tokens", usage.inputTokens())
      .put("completion_tokens", usage.outputTokens())
      .put("total_tokens", usage.inputTokens() + usage.outputTokens());
    writeData(mapper.writeValueAsString(chunk));
  }

  private void writeDelta(ObjectNode delta, String finishReason){
    ObjectNode chunk = newChunk();
    ObjectNode choice = chunk.putArray("choices").addObject();
    choice.put("index", 0);
    choice.set("delta", delta);
    choice.put("finish_reason", finishReason);
    writeData(mapper.writeValueAsString(chunk));
  }

  private ObjectNode newChunk(){
    return mapper
      .createObjectNode()
      .put("id", id)
      .put("object", "chat.completion.chunk")
      .put("created", created)
      .put("model", alias);
  }

  private void writeData(String data){
    output.accept("data: " + data + "\n\n");
  }

  private static String toOpenAI(FinishReason reason){
    return switch(reason){
      case STOP, OTHER -> "stop";
      case MAX_TOKENS -> "length";
      case TOOL_CALLS -> "tool_calls";
      case CONTENT_FILTER -> "content_filter";
    };
  }

  private void writeError(GatewayException error){
    ObjectNode json = mapper.createObjectNode();
    json.putObject("error")
      .put("message", error.getMessage())
      .put("type", "gateway_error")
      .put("code", error.code());
    writeData(mapper.writeValueAsString(json));
  }
}
