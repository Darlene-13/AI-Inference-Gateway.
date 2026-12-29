package io.github.darlene.gateway.core;

public enum FinishReason {
  STOP,
  MAX_TOKENS,
  TOOL_CALLS,
  CONTENT_FILTER,
  OTHER
}
