package io.github.darlene.gateway.providers;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.darlene.gateway.core.ChatRequest;
import io.github.darlene.gateway.core.ContentPart;
import io.github.darlene.gateway.core.Message;
import io.github.darlene.gateway.core.Role;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class OpenAIRequestWriterTest {

  private static final Message HELLO = message(Role.USER, new ContentPart.Text("hello"));

  private final JsonMapper mapper = JsonMapper.builder().build();
  private final OpenAIRequestWriter writer = new OpenAIRequestWriter(mapper);

  @Test
  void writesASimpleRequest() {
    assertJson(
        """
        {
          "model": "llama",
          "max_tokens": 100,
          "stream": true,
          "stream_options": {"include_usage": true},
          "messages": [
            {"role": "system", "content": "Be brief."},
            {"role": "user", "content": "hello"}
          ]
        }
        """,
        write(
            new ChatRequest(
                "llama",
                List.of(message(Role.SYSTEM, new ContentPart.Text("Be brief.")), HELLO),
                100,
                true,
                Map.of())));
  }

  @Test
  void alwaysStreamsAndLeavesOutMissingMaxTokens() {
    assertJson(
        """
        {
          "model": "llama",
          "stream": true,
          "stream_options": {"include_usage": true},
          "messages": [{"role": "user", "content": "hello"}]
        }
        """,
        write(new ChatRequest("llama", List.of(HELLO), null, false, Map.of())));
  }

  @Test
  void writesToolCallsAndResults() {
    var call = new ContentPart.ToolCall("call_1", "get_weather", "{\"city\":\"Nairobi\"}");

    assertJson(
        """
        [
          {
            "role": "assistant",
            "content": "Checking.",
            "tool_calls": [
              {
                "id": "call_1",
                "type": "function",
                "function": {
                  "name": "get_weather",
                  "arguments": "{\\"city\\":\\"Nairobi\\"}"
                }
              }
            ]
          },
          {"role": "tool", "tool_call_id": "call_1", "content": "22C"},
          {"role": "tool", "tool_call_id": "call_2", "content": "sunny"}
        ]
        """,
        writeMessages(
            message(Role.ASSISTANT, new ContentPart.Text("Checking."), call),
            message(
                Role.TOOL,
                new ContentPart.ToolResult("call_1", "22C"),
                new ContentPart.ToolResult("call_2", "sunny"))));
  }

  @Test
  void keepsTextSentWithAToolResult() {
    assertJson(
        """
        [
          {"role": "tool", "tool_call_id": "call_1", "content": "22C"},
          {"role": "user", "content": "And tomorrow?"}
        ]
        """,
        writeMessages(
            message(
                Role.USER,
                new ContentPart.ToolResult("call_1", "22C"),
                new ContentPart.Text("And tomorrow?"))));
  }

  @Test
  void forwardsExtensionsButNeverLetsThemReplaceOurFields() {
    var extensions = new HashMap<String, Object>();
    extensions.put("temperature", 0.2);
    extensions.put("stop", null);
    extensions.put("model", "other");
    extensions.put("stream", false);
    extensions.put("messages", List.of());

    assertJson(
        """
        {
          "temperature": 0.2,
          "stop": null,
          "model": "llama",
          "stream": true,
          "stream_options": {"include_usage": true},
          "messages": [{"role": "user", "content": "hello"}]
        }
        """,
        write(new ChatRequest("llama", List.of(HELLO), null, true, extensions)));
  }

  private JsonNode write(ChatRequest request) {
    return mapper.readTree(writer.write(request));
  }

  private JsonNode writeMessages(Message... messages) {
    return write(new ChatRequest("llama", List.of(messages), null, true, Map.of()))
        .get("messages");
  }

  private void assertJson(String expected, JsonNode actual) {
    assertEquals(mapper.readTree(expected), actual);
  }

  private static Message message(Role role, ContentPart... parts) {
    return new Message(role, List.of(parts));
  }
}
