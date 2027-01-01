package io.github.darlene.gateway.providers;

import io.github.darlene.gateway.core.ErrorKind;
import io.github.darlene.gateway.core.FinishReason;
import io.github.darlene.gateway.core.GatewayException;
import io.github.darlene.gateway.core.StreamEvent;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.UncheckedIOException;
import java.util.Iterator;
import java.util.function.Consumer;

/** Turns one OpenAI streamed reply into StreamEvents. Create a new reader for each reply. */
final class OpenAIStreamReader {

  private static final String DATA_PREFIX = "data:";
  private static final String DONE = "[DONE]";

  private final String provider;
  private final JsonMapper mapper;
  private final Consumer<StreamEvent> sink;

  private boolean started;
  private FinishReason finishReason;

  OpenAIStreamReader (String provider, JsonMapper mapper, Consumer<StreamEvent> sink){
    this.provider = provider;
    this.mapper = mapper;
    this.sink = sink;
  }

  void read (Iterator<String> lines){
    String line;
    while ((line = nextLine(lines)) != null){
      if (!line.startsWith(DATA_PREFIX)){
        continue;
      }

      String data = line.substring(DATA_PREFIX.length()).strip();
      if (data.equals(DONE)){
        break;
      }

      readChunk(parse(data));

    }

    if (finishReason == null){
      throw failure("provider_stream_interrupted", "The provider's reply ended early.", null);
    }

    sink.accept(new StreamEvent.End(finishReason));
  }

  /** Whether any event has been sent. After that, another provider can't take over. */
  boolean started(){
    return started;
  }

  /** The next line, or null at the end of the reply. */
  private String nextLine(Iterator<String> lines){
    try{
      return lines.hasNext() ? lines.next() : null;
    } catch (UncheckedIOException e){
      throw failure("provider_stream_interrupted", "The provider's reply ended early.", e);
    }
  }

  private void readChunk(JsonNode chunk){

    if (chunk.hasNonNull("error")){
      throw failure("provider_error", "The provider reported an error.", null);
    }

    if (!started){
      started = true;
      sink.accept(new StreamEvent.Start(text(chunk.path("id")), text(chunk.path("model"))));
    }

    JsonNode choice = chunk.path("choices").path(0);
    String content = text(choice.path("delta").path("content"));

    if (!content.isEmpty()){
      sink.accept(new StreamEvent.TextDelta(content));
    }
    String reason = text(choice.path("finish_reason"));
    if (!reason.isEmpty()){
      finishReason = toFinishReason(reason);
    }

    for (JsonNode call : choice.path("delta").path("tool_calls")){
      readToolCall(call);
    }
    JsonNode usage = chunk.path("usage");
    if (usage.isObject()){
      sink.accept(
        new StreamEvent.Usage(
          usage.path("prompt_tokens").asLong(0),
          usage.path("completion_tokens").asLong(0)
        )
      );
    }
  }

  private JsonNode parse(String data){
    try{
      return mapper.readTree(data);
    } catch (JacksonException e){
      throw failure("provider_invalid_reply", "The provider sent an invalid reply.", e);
    }
  }

  private static FinishReason toFinishReason (String reason){
    return switch (reason){
      case "stop" -> FinishReason.STOP;
      case "length" -> FinishReason.MAX_TOKENS;
      case "tool_calls" -> FinishReason.TOOL_CALLS;
      case "content_filter" -> FinishReason.CONTENT_FILTER;
      default -> FinishReason.OTHER;
    };
  }

  private static String text (JsonNode node){
    return node.isString() ? node.stringValue() : "";
  }

  private GatewayException failure(String code, String message, Throwable cause){
    return new GatewayException(ErrorKind.PROVIDER_ERROR, code, message, provider, cause);
  }

  private void readToolCall(JsonNode call){
    JsonNode function = call.path("function");

    sink.accept(
      new StreamEvent.ToolCallDelta(
        call.path("index").asInt(0),
        textOrNull(call.path("id")),
        textOrNull(function.path("name")),
        text(function.path("arguments"))
      )
    );
  }

  private static String textOrNull(JsonNode node){
    return node.isString()?  node.stringValue() : null;
  }
}
