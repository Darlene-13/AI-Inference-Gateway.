package io.github.darlene.gateway.providers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.darlene.gateway.core.ErrorKind;
import io.github.darlene.gateway.core.FinishReason;
import io.github.darlene.gateway.core.GatewayException;
import io.github.darlene.gateway.core.StreamEvent;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

class OpenAIStreamReaderTest {

  private static final String HEL =
      """
      data: {"id":"c1","model":"llama","choices":[{"delta":{"role":"assistant","content":"Hel"},"finish_reason":null}]}""";
  private static final String LO =
      """
      data: {"id":"c1","model":"llama","choices":[{"delta":{"content":"lo"},"finish_reason":null}]}""";
  private static final String STOP = finish("stop");
  private static final String DONE = "data: [DONE]";

  private final List<StreamEvent> received = new ArrayList<>();

  @Test
  void readsTextAndTheEnding() {
    read(HEL, "", LO, "", STOP, "", DONE);

    assertEquals(
        List.of(
            new StreamEvent.Start("c1", "llama"),
            new StreamEvent.TextDelta("Hel"),
            new StreamEvent.TextDelta("lo"),
            new StreamEvent.End(FinishReason.STOP)),
        received);
  }

  @Test
  void readsARecordedOllamaReply() throws IOException {
    readRecording("ollama-text-reply.txt");

    var text =
        received.stream()
            .filter(StreamEvent.TextDelta.class::isInstance)
            .map(StreamEvent.TextDelta.class::cast)
            .map(StreamEvent.TextDelta::text)
            .collect(Collectors.joining());
    var start = assertInstanceOf(StreamEvent.Start.class, received.getFirst());
    assertEquals("qwen2.5:0.5b", start.model());
    assertEquals("Hello, how are you today?", text);
    assertEquals(
        List.of(new StreamEvent.Usage(35, 8), new StreamEvent.End(FinishReason.STOP)),
        received.subList(received.size() - 2, received.size()));
  }

  @Test
  void readsARecordedOllamaToolCall() throws IOException {
    readRecording("ollama-tool-call-reply.txt");

    assertEquals(
        List.of(
            new StreamEvent.ToolCallDelta(
                0, "call_nvc4bhaf", "get_weather", "{\"city\":\"Nairobi\"}"),
            new StreamEvent.Usage(155, 21),
            new StreamEvent.End(FinishReason.TOOL_CALLS)),
        received.subList(1, received.size()));
  }

  @Test
  void readsToolCallsSentInFragments() {
    read(
        toolCalls(
            """
            {"index":0,"id":"call_1","function":{"name":"get_weather","arguments":""}},
            {"index":1,"id":"call_2","function":{"name":"get_time","arguments":"{}"}}"""),
        toolCalls("{\"index\":0,\"function\":{\"arguments\":\"{\\\"city\\\":\"}}"),
        toolCalls("{\"index\":0,\"function\":{\"arguments\":\"\\\"Nairobi\\\"}\"}}"),
        finish("tool_calls"),
        DONE);

    assertEquals(
        List.of(
            new StreamEvent.ToolCallDelta(0, "call_1", "get_weather", ""),
            new StreamEvent.ToolCallDelta(1, "call_2", "get_time", "{}"),
            new StreamEvent.ToolCallDelta(0, null, null, "{\"city\":"),
            new StreamEvent.ToolCallDelta(0, null, null, "\"Nairobi\"}"),
            new StreamEvent.End(FinishReason.TOOL_CALLS)),
        received.subList(1, received.size()));
  }

  @Test
  void ignoresNullUsage() {
    read(HEL.replace("\"choices\"", "\"usage\":null,\"choices\""), STOP, DONE);

    assertEquals(3, received.size());
  }

  @Test
  void ignoresOtherLinesAndAllowsNoSpaceAfterTheColon() {
    read(": keep-alive", "event: message", HEL.replace("data: ", "data:"), STOP, DONE);

    assertEquals(new StreamEvent.TextDelta("Hel"), received.get(1));
    assertEquals(3, received.size());
  }

  @Test
  void ignoresAnythingAfterDone() {
    read(HEL, STOP, DONE, LO);

    assertEquals(new StreamEvent.End(FinishReason.STOP), received.getLast());
    assertEquals(3, received.size());
  }

  @ParameterizedTest
  @CsvSource({
    "stop,           STOP",
    "length,         MAX_TOKENS",
    "tool_calls,     TOOL_CALLS",
    "content_filter, CONTENT_FILTER",
    "something_new,  OTHER",
  })
  void translatesFinishReasons(String reason, FinishReason expected) {
    read(HEL, finish(reason), DONE);

    assertEquals(new StreamEvent.End(expected), received.getLast());
  }

  @Test
  void failsWhenTheReplyIsCutOff() {
    var error = readFailure(HEL, LO);

    assertEquals("provider_stream_interrupted", error.code());
    assertEquals(3, received.size());
    assertFalse(received.getLast() instanceof StreamEvent.End);
  }

  @Test
  void failsBeforeAnyEventWhenTheReplyIsEmpty() {
    assertEquals("provider_stream_interrupted", readFailure().code());
    assertEquals(List.of(), received);
  }

  @Test
  void failsOnInvalidJson() {
    var error = readFailure(HEL, "data: {oops");

    assertEquals("provider_invalid_reply", error.code());
    assertInstanceOf(JacksonException.class, error.getCause());
  }

  @Test
  void hidesTheProvidersOwnErrorMessage() {
    var error = readFailure("data: {\"error\":{\"message\":\"account 123 is suspended\"}}");

    assertEquals("provider_error", error.code());
    assertFalse(error.getMessage().contains("123"));
    assertEquals(List.of(), received);
  }

  private void read(String... lines) {
    new OpenAIStreamReader("ollama", JsonMapper.builder().build(), received::add)
        .read(List.of(lines).iterator());
  }

  private void readRecording(String name) throws IOException {
    try (var file = getClass().getResourceAsStream("/openai/" + name)) {
      read(new String(file.readAllBytes(), StandardCharsets.UTF_8).split("\n"));
    }
  }

  private GatewayException readFailure(String... lines) {
    var error = assertThrows(GatewayException.class, () -> read(lines));
    assertEquals(ErrorKind.PROVIDER_ERROR, error.kind());
    assertEquals("ollama", error.provider());
    return error;
  }

  private static String toolCalls(String calls) {
    return "data: {\"choices\":[{\"delta\":{\"tool_calls\":["
        + calls.replace("\n", "")
        + "]},\"finish_reason\":null}]}";
  }

  private static String finish(String reason) {
    return "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"" + reason + "\"}]}";
  }
}
