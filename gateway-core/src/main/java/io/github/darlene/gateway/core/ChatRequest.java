package io.github.darlene.gateway.core;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public record ChatRequest (String model,
                           List<Message> messages,
                           Integer maxTokens,
                           boolean stream,
                           Map<String, Object> extensions){

  public ChatRequest {
    if (model == null || model.isBlank()){
      throw new GatewayException(
        ErrorKind.INVALID_REQUEST, "missing_model", "The model is required."
      );
    }
    if (messages == null || messages.isEmpty()){
      throw new GatewayException(
        ErrorKind.INVALID_REQUEST, "missing_messages", "At least one message is required."
      );
    }

    if (maxTokens != null && maxTokens <= 0){
      throw new GatewayException(
        ErrorKind.INVALID_REQUEST, "invalid_max_tokens", "Max tokens must be greater than 0."
      );
    }

    messages = List.copyOf(messages);
    extensions = extensions == null ? Map.of() : Collections.unmodifiableMap(
      new LinkedHashMap<>(extensions)
    );
  }

  public ChatRequest withModel(String newModel){
    return new ChatRequest(newModel, messages, maxTokens, stream, extensions);
  }
}
