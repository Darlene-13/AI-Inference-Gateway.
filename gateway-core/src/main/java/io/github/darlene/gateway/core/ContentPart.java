package io.github.darlene.gateway.core;

public sealed interface ContentPart {
  record Text(String text) implements ContentPart{}

  record ToolCall(String id, String name, String arguments) implements ContentPart{}

  record ToolResult(String toolCallId, String content) implements ContentPart{}
}
