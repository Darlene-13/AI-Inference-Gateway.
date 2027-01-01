package io.github.darlene.gateway.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.darlene.gateway.core.ErrorKind;
import io.github.darlene.gateway.core.FinishReason;
import io.github.darlene.gateway.core.GatewayException;
import io.github.darlene.gateway.core.StreamEvent;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class OpenAIStreamWriterTest {

  private static final StreamEvent START = new StreamEvent.Start("chatcmpl-1", "qwen2.5:0.5b");
  private static final StreamEvent END = new StreamEvent.End(FinishReason.STOP);

  private final JsonMapper mapper = JsonMapper.builder().build();

  @Test
  void writesATextReplyExactly() {
    var output = write(false, START, new StreamEvent.TextDelta("Hi"), END);

    String before =
        "data: {\"id\":\"chatcmpl-1\",\"object\":\"chat.completion.chunk\","
            + "\"created\":1700000000,\"model\":\"fast\",\"choices\":[{\"index\":0,\"delta\":";
    assertEquals(
        List.of(
            before + "{\"role\":\"assistant\",\"content\":\"\"},\"finish_reason\":null}]}\n\n",
            before + "{\"content\":\"Hi\"},\"finish_reason\":null}]}\n\n",
            before + "{},\"finish_reason\":\"stop\"}]}\n\n",
            "data: [DONE]\n\n"),
        output);
  }

  @Test
  void neverShowsTheRealModelName() {
    var output = write(true, START, new StreamEvent.TextDelta("Hi"), usage(), END);

    assertFalse(String.join("", output).contains("qwen"));
  }

  @Test
  void newLinesInTextStayInsideOneEvent() {
    var output = write(false, START, new StreamEvent.TextDelta("one\n\ntwo \"quoted\""));

    String event = output.get(1);
    assertEquals(event.length() - 2, event.indexOf('\n'));
    assertEquals("one\n\ntwo \"quoted\"", delta(event).path("content").stringValue());
  }

  @Test
  void writesUsageAfterTheFinishReason() {
    var output = write(true, START, usage(), END);

    assertEquals(4, output.size());
    assertEquals("stop", choice(output.get(1)).path("finish_reason").stringValue());
    JsonNode chunk = json(output.get(2));
    assertTrue(chunk.path("choices").isArray());
    assertTrue(chunk.path("choices").isEmpty());
    assertEquals(
        mapper.readTree(
            "{\"prompt_tokens\":12,\"completion_tokens\":30,\"total_tokens\":42}"),
        chunk.path("usage"));
    assertEquals("data: [DONE]\n\n", output.get(3));
  }

  @Test
  void leavesUsageOutWhenTheAppDidNotAsk() {
    var output = write(false, START, usage(), END);

    assertEquals(3, output.size());
    assertFalse(String.join("", output).contains("usage"));
  }

  @Test
  void leavesUsageOutWhenTheProviderSentNone() {
    var output = write(true, START, END);

    assertEquals(3, output.size());
    assertFalse(String.join("", output).contains("usage"));
  }

  @Test
  void writesAToolCallInPieces() {
    var output =
        write(
            false,
            START,
            new StreamEvent.ToolCallDelta(1, "call_1", "get_weather", ""),
            new StreamEvent.ToolCallDelta(1, null, null, "{\"city\":"));

    assertEquals(
        mapper.readTree(
            """
            {"tool_calls":[{"index":1,"id":"call_1","type":"function",
              "function":{"name":"get_weather","arguments":""}}]}
            """),
        delta(output.get(1)));
    assertEquals(
        mapper.readTree(
            """
            {"tool_calls":[{"index":1,"function":{"arguments":"{\\"city\\":"}}]}
            """),
        delta(output.get(2)));
  }

  @Test
  void sendsTheToolCallIdEvenWithoutAName() {
    var output = write(false, START, new StreamEvent.ToolCallDelta(0, "call_1", null, "{}"));

    JsonNode call = delta(output.get(1)).path("tool_calls").path(0);
    assertEquals("call_1", call.path("id").stringValue());
    assertFalse(call.path("function").has("name"));
  }

  @ParameterizedTest
  @CsvSource({
    "STOP, stop",
    "OTHER, stop",
    "MAX_TOKENS, length",
    "TOOL_CALLS, tool_calls",
    "CONTENT_FILTER, content_filter"
  })
  void translatesTheFinishReason(FinishReason reason, String expected) {
    var output = write(false, START, new StreamEvent.End(reason));

    assertEquals(expected, choice(output.get(1)).path("finish_reason").stringValue());
  }

  @Test
  void aFailureSendsAnErrorAndNoDone() {
    var error =
        new GatewayException(ErrorKind.PROVIDER_ERROR, "provider_failed", "The provider stopped.");

    var output =
        write(false, START, new StreamEvent.TextDelta("Hi"), new StreamEvent.Failed(error));

    assertEquals(3, output.size());
    assertEquals(
        mapper.readTree(
            """
            {"error":{"message":"The provider stopped.","type":"gateway_error",
              "code":"provider_failed"}}
            """),
        json(output.get(2)));
  }

  private List<String> write(boolean includeUsage, StreamEvent... events) {
    var output = new ArrayList<String>();
    var writer = new OpenAIStreamWriter(mapper, "fast", includeUsage, 1_700_000_000L, output::add);
    for (StreamEvent event : events) {
      writer.accept(event);
    }
    return output;
  }

  private static StreamEvent usage() {
    return new StreamEvent.Usage(12, 30);
  }

  private JsonNode json(String event) {
    assertTrue(event.startsWith("data: ") && event.endsWith("\n\n"), event);
    return mapper.readTree(event.substring("data: ".length()));
  }

  private JsonNode choice(String event) {
    return json(event).path("choices").path(0);
  }

  private JsonNode delta(String event) {
    return choice(event).path("delta");
  }
}
