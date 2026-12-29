package io.github.darlene.gateway.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class ChatRequestTest {

  private static final Message HELLO =
      new Message(Role.USER, List.of(new ContentPart.Text("hello")));

  @Test
  void keepsValidValues() {
    var request = new ChatRequest("fast", List.of(HELLO), 100, true, Map.of("seed", 7));

    assertEquals("fast", request.model());
    assertEquals(List.of(HELLO), request.messages());
    assertEquals(100, request.maxTokens());
    assertTrue(request.stream());
    assertEquals(Map.of("seed", 7), request.extensions());
  }

  @Test
  void optionalValuesMayBeMissing() {
    var request = new ChatRequest("fast", List.of(HELLO), null, false, null);

    assertNull(request.maxTokens());
    assertEquals(Map.of(), request.extensions());
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = "  ")
  void rejectsMissingModel(String model) {
    assertInvalid("missing_model", model, List.of(HELLO), null);
  }

  @ParameterizedTest
  @NullAndEmptySource
  void rejectsMissingMessages(List<Message> messages) {
    assertInvalid("missing_messages", "fast", messages, null);
  }

  @ParameterizedTest
  @ValueSource(ints = {0, -1})
  void rejectsMaxTokensBelowOne(int maxTokens) {
    assertInvalid("invalid_max_tokens", "fast", List.of(HELLO), maxTokens);
  }

  @Test
  void isNotAffectedByLaterChangesToItsInputs() {
    var messages = new ArrayList<>(List.of(HELLO));
    var extensions = new HashMap<String, Object>(Map.of("seed", 7));
    var request = new ChatRequest("fast", messages, null, false, extensions);

    messages.clear();
    extensions.clear();

    assertEquals(List.of(HELLO), request.messages());
    assertEquals(Map.of("seed", 7), request.extensions());
    assertThrows(UnsupportedOperationException.class, () -> request.messages().clear());
    assertThrows(UnsupportedOperationException.class, () -> request.extensions().clear());
  }

  @Test
  void extensionsKeepJsonNulls() {
    var extensions = new HashMap<String, Object>();
    extensions.put("stop", null);

    var request = new ChatRequest("fast", List.of(HELLO), null, false, extensions);

    assertTrue(request.extensions().containsKey("stop"));
    assertNull(request.extensions().get("stop"));
  }

  private static void assertInvalid(
      String code, String model, List<Message> messages, Integer maxTokens) {
    var error =
        assertThrows(
            GatewayException.class,
            () -> new ChatRequest(model, messages, maxTokens, false, Map.of()));

    assertEquals(ErrorKind.INVALID_REQUEST, error.kind());
    assertEquals(code, error.code());
  }
}
