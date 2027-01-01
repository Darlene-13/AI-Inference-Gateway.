package io.github.darlene.gateway.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.darlene.gateway.core.ChatRequest;
import io.github.darlene.gateway.core.ContentPart;
import io.github.darlene.gateway.core.ErrorKind;
import io.github.darlene.gateway.core.GatewayException;
import io.github.darlene.gateway.core.Message;
import io.github.darlene.gateway.core.Role;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

class OpenAIRequestReaderTest {

  private static final String HELLO = "{\"role\":\"user\",\"content\":\"hello\"}";

  private final OpenAIRequestReader reader =
      new OpenAIRequestReader(JsonMapper.builder().build());

  @Test
  void readsASimpleRequest() {
    var request =
        reader.read(
            """
            {
              "model": "fast",
              "max_tokens": 100,
              "stream": true,
              "messages": [
                {"role": "system", "content": "Be brief."},
                {"role": "user", "content": "hello"}
              ]
            }
            """);

    assertEquals(
        new ChatRequest(
            "fast",
            List.of(
                new Message(Role.SYSTEM, List.of(new ContentPart.Text("Be brief."))),
                new Message(Role.USER, List.of(new ContentPart.Text("hello")))),
            100,
            true,
            Map.of()),
        request);
  }

  @Test
  void optionalFieldsMayBeMissing() {
    var request = reader.read(body(HELLO, ""));

    assertNull(request.maxTokens());
    assertFalse(request.stream());
  }

  @Test
  void keepsUnknownFieldsAsExtensions() {
    var expected = new HashMap<String, Object>();
    expected.put("temperature", 0.2);
    expected.put("stop", null);
    expected.put("tools", List.of(Map.of("type", "function")));

    var request =
        reader.read(
            body(
                HELLO,
                ",\"temperature\":0.2,\"stop\":null,\"tools\":[{\"type\":\"function\"}]"));

    assertEquals(expected, request.extensions());
  }

  @Test
  void readsTextSentAsParts() {
    var message =
        onlyMessage(
            """
            {"role":"user","content":[{"type":"text","text":"one"},{"type":"text","text":"two"}]}""");

    assertEquals(
        List.of(new ContentPart.Text("one"), new ContentPart.Text("two")), message.parts());
  }

  @Test
  void readsToolCalls() {
    var message =
        onlyMessage(
            """
            {"role":"assistant","content":null,"tool_calls":[{"id":"call_1","type":"function",\
            "function":{"name":"get_weather","arguments":"{\\"city\\":\\"Nairobi\\"}"}}]}""");

    assertEquals(
        new Message(
            Role.ASSISTANT,
            List.of(new ContentPart.ToolCall("call_1", "get_weather", "{\"city\":\"Nairobi\"}"))),
        message);
  }

  @Test
  void readsToolResults() {
    assertEquals(
        new Message(Role.TOOL, List.of(new ContentPart.ToolResult("call_1", "22C"))),
        onlyMessage("{\"role\":\"tool\",\"tool_call_id\":\"call_1\",\"content\":\"22C\"}"));
  }

  @ParameterizedTest
  @CsvSource({
    "system,    SYSTEM",
    "developer, SYSTEM",
    "user,      USER",
    "assistant, ASSISTANT",
  })
  void readsRoles(String role, Role expected) {
    assertEquals(
        expected, onlyMessage("{\"role\":\"" + role + "\",\"content\":\"hi\"}").role());
  }

  @Test
  void prefersTheNewerMaxTokensField() {
    var request = reader.read(body(HELLO, ",\"max_tokens\":1,\"max_completion_tokens\":2"));

    assertEquals(2, request.maxTokens());
    assertEquals(Map.of(), request.extensions());
  }

  @ParameterizedTest
  @ValueSource(strings = {"1.5", "\"ten\"", "99999999999"})
  void rejectsMaxTokensThatAreNotWholeNumbers(String value) {
    assertInvalid(
        "invalid_max_tokens",
        "Max tokens must be a whole number.",
        body(HELLO, ",\"max_tokens\":" + value));
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "{secret prompt", "[]", "null", "\"text\""})
  void rejectsABodyThatIsNotAJsonObject(String json) {
    assertInvalid("invalid_json", "The request body must be a JSON object.", json);
  }

  @Test
  void rejectsMissingModelAndMessages() {
    assertInvalid("missing_model", "The model is required.", "{}");
    assertInvalid(
        "missing_messages", "At least one message is required.", "{\"model\":\"fast\"}");
  }

  @Test
  void rejectsAnUnknownRole() {
    assertInvalid(
        "invalid_role",
        "Unknown message role: 'boss'.",
        body("{\"role\":\"boss\",\"content\":\"hi\"}", ""));
  }

  @Test
  void rejectsContentItCannotPassOn() {
    assertInvalid(
        "unsupported_content",
        "Unsupported content type: 'image_url'.",
        body("{\"role\":\"user\",\"content\":[{\"type\":\"image_url\"}]}", ""));
  }

  private Message onlyMessage(String message) {
    var messages = reader.read(body(message, "")).messages();
    assertEquals(1, messages.size());
    return messages.getFirst();
  }

  private void assertInvalid(String code, String message, String json) {
    var error = assertThrows(GatewayException.class, () -> reader.read(json));
    assertEquals(ErrorKind.INVALID_REQUEST, error.kind());
    assertEquals(code, error.code());
    assertEquals(message, error.getMessage());
  }

  private static String body(String message, String otherFields) {
    return "{\"model\":\"fast\",\"messages\":[" + message + "]" + otherFields + "}";
  }
}
