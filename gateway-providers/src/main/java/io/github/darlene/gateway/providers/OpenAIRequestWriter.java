package io.github.darlene.gateway.providers;

import io.github.darlene.gateway.core.ChatRequest;
import io.github.darlene.gateway.core.ContentPart;
import io.github.darlene.gateway.core.Message;
import java.util.Locale;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

final class OpenAIRequestWriter {

  private final JsonMapper mapper;

  OpenAIRequestWriter(JsonMapper mapper){
    this.mapper = mapper;
  }

  String write(ChatRequest request){
    ObjectNode body = mapper.createObjectNode();
    request.extensions().forEach((name, value) -> body.set(name, mapper.valueToTree(value)));

    body.put("model", request.model());
    if (request.maxTokens() != null){
      body.put("max_tokens", request.maxTokens());
    }
    body.put("stream", true);
    body.putObject("stream_options").put("include_usage", true);

    ArrayNode messages = body.putArray("messages");
    request.messages().forEach(message -> addMessage(messages, message));
    return mapper.writeValueAsString(body);
  }

  private void addMessage(ArrayNode messages, Message message){
    StringBuilder text = new StringBuilder();
    ArrayNode toolCalls = mapper.createArrayNode();
    boolean onlyToolResults = !message.parts().isEmpty();

    for (ContentPart part: message.parts()){
      switch (part){
        case ContentPart.Text(String value) -> text.append(value);
        case ContentPart.ToolCall call -> addToolCall(toolCalls, call);
        case ContentPart.ToolResult result -> addToolResult(messages, result);
      }
      onlyToolResults &= part instanceof ContentPart.ToolResult;
    }
    if (onlyToolResults){
      return;
    }

    ObjectNode json = messages.addObject();
    json.put("role", message.role().name().toLowerCase(Locale.ROOT));
    json.put("content", text.toString());
    if (!toolCalls.isEmpty()){
      json.set("tool_calls", toolCalls);
    }
  }

  private void addToolCall(ArrayNode toolCalls, ContentPart.ToolCall call){
    ObjectNode json = toolCalls.addObject();
    json.put("id",  call.id());
    json.put("type", "function");
    json.putObject("function").put("name", call.name()).put("arguments", call.arguments());
  }

  private void addToolResult(ArrayNode messages, ContentPart.ToolResult result){
    messages
      .addObject()
      .put("role", "tool")
      .put("tool_call_id", result.toolCallId())
      .put("content", result.content());
  }
}
