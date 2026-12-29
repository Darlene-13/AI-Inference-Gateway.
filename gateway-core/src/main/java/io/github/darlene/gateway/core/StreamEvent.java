package io.github.darlene.gateway.core;

public sealed interface StreamEvent {
  record Start(String id, String model) implements StreamEvent{}

  record TextDelta(String text) implements StreamEvent{}

  record ToolCallDelta(int index, String id, String name, String argumentsFragment) implements StreamEvent{}

  record Usage(long inputTokens, long outputTokens) implements StreamEvent{}

  record End(FinishReason reason) implements StreamEvent{}

  record Failed(GatewayException error) implements StreamEvent{}
}

