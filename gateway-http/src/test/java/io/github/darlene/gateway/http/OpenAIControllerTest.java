package io.github.darlene.gateway.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.darlene.gateway.core.ChatRequest;
import io.github.darlene.gateway.core.ErrorKind;
import io.github.darlene.gateway.core.FinishReason;
import io.github.darlene.gateway.core.GatewayException;
import io.github.darlene.gateway.core.Provider;
import io.github.darlene.gateway.core.Route;
import io.github.darlene.gateway.core.Router;
import io.github.darlene.gateway.core.StreamEvent;
import io.github.darlene.gateway.core.Target;
import jakarta.servlet.ServletOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class OpenAIControllerTest {

  private static final StreamEvent START = new StreamEvent.Start("chatcmpl-1", "real-model");
  private static final StreamEvent HELLO = new StreamEvent.TextDelta("héllo 👋");
  private static final StreamEvent USAGE = new StreamEvent.Usage(3, 4);
  private static final StreamEvent END = new StreamEvent.End(FinishReason.STOP);

  private final JsonMapper mapper = JsonMapper.builder().build();
  private final List<ChatRequest> received = new ArrayList<>();

  @Test
  void streamsTheAnswer() throws Exception {
    var response = post(sends(START, HELLO, USAGE, END), body(""));

    assertEquals(200, response.getStatus());
    assertEquals("text/event-stream;charset=UTF-8", response.getContentType());
    String text = response.getContentAsString(StandardCharsets.UTF_8);
    assertTrue(text.contains("héllo 👋"), text);
    assertTrue(text.contains("\"model\":\"fast\""), text);
    assertFalse(text.contains("usage"), text);
    assertTrue(text.endsWith("data: [DONE]\n\n"), text);
    assertEquals("real-model", received.getFirst().model());
  }

  @Test
  void sendsEachEventAsSoonAsItArrives() throws Exception {
    var response = new MockHttpServletResponse();
    var sizes = new ArrayList<Integer>();
    Provider provider =
        provider(
            (request, sink) -> {
              assertFalse(response.isCommitted());
              for (StreamEvent event : List.of(START, HELLO, END)) {
                sink.accept(event);
                assertTrue(response.isCommitted());
                sizes.add(response.getContentAsByteArray().length);
              }
            });

    controller(provider).chat(body(""), response);

    assertEquals(3, sizes.size());
    assertTrue(sizes.get(0) > 0 && sizes.get(0) < sizes.get(1) && sizes.get(1) < sizes.get(2));
  }

  @ParameterizedTest
  @CsvSource({"true, true", "false, false", "null, false"})
  void sendsUsageOnlyWhenAsked(String includeUsage, boolean expected) throws Exception {
    var response =
        post(
            sends(START, USAGE, END),
            body(",\"stream_options\":{\"include_usage\":" + includeUsage + "}"));

    assertEquals(expected, response.getContentAsString().contains("\"total_tokens\":7"));
  }

  @Test
  void refusesARequestWithoutStreaming() throws Exception {
    var response =
        post(
            sends(START, END),
            "{\"model\":\"fast\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}");

    assertError(response, 400, "streaming_required");
    assertTrue(received.isEmpty());
  }

  @ParameterizedTest
  @ValueSource(strings = {"not json", "[]"})
  void refusesABodyThatIsNotAJsonObject(String body) throws Exception {
    assertError(post(sends(START, END), body), 400, "invalid_json");
  }

  @Test
  void anUnknownModelIsNotFound() throws Exception {
    var response = post(sends(START, END), body("").replace("fast", "nope"));

    assertError(response, 404, "model_not_found");
  }

  @ParameterizedTest
  @CsvSource({
    "INVALID_REQUEST, 400",
    "MODEL_NOT_FOUND, 404",
    "GATEWAY_RATE_LIMITED, 429",
    "BUDGET_EXCEEDED, 429",
    "PROVIDER_RATE_LIMITED, 429",
    "CLIENT_CANCELLED, 499",
    "PROVIDER_CREDENTIALS_REJECTED, 502",
    "PROVIDER_ERROR, 502",
    "PROVIDER_QUOTA_EXHAUSTED, 503",
    "PROVIDER_UNAVAILABLE, 503",
    "PROVIDER_TIMEOUT, 504"
  })
  void aFailureBeforeTheAnswerGetsItsOwnStatus(ErrorKind kind, int status) throws Exception {
    var provider =
        provider(
            (request, sink) -> {
              throw new GatewayException(kind, "some_code", "It failed.");
            });

    var response = post(provider, body(""));

    assertError(response, status, "some_code");
    assertEquals("It failed.", json(response).path("error").path("message").stringValue());
  }

  @Test
  void aFailureDuringTheAnswerEndsTheStreamWithAnError() throws Exception {
    var error = new GatewayException(ErrorKind.PROVIDER_ERROR, "broke", "It broke.");

    var response = post(sends(START, HELLO, new StreamEvent.Failed(error)), body(""));

    assertEquals(200, response.getStatus());
    String text = response.getContentAsString();
    assertTrue(text.contains("\"code\":\"broke\""), text);
    assertFalse(text.contains("[DONE]"), text);
  }

  @Test
  void anErrorAfterTheReplyBeganAddsNothing() {
    var response = new MockHttpServletResponse();
    response.setCommitted(true);
    var error = new GatewayException(ErrorKind.CLIENT_CANCELLED, "client_cancelled", "Gone.");

    assertNull(controller(sends()).handle(error, response));
  }

  @Test
  void stopsTheProviderWhenTheClientDisconnects() {
    var sent = new ArrayList<StreamEvent>();
    Provider provider =
        provider(
            (request, sink) -> {
              for (StreamEvent event : List.of(START, HELLO, END)) {
                sink.accept(event);
                sent.add(event);
              }
            });
    var response =
        new MockHttpServletResponse() {
          @Override
          public ServletOutputStream getOutputStream() {
            return new BrokenOutput();
          }
        };

    var error =
        assertThrows(
            GatewayException.class, () -> controller(provider).chat(body(""), response));

    assertEquals(ErrorKind.CLIENT_CANCELLED, error.kind());
    assertTrue(sent.isEmpty());
  }

  private MockHttpServletResponse post(Provider provider, String body) throws Exception {
    MockMvc mvc = MockMvcBuilders.standaloneSetup(controller(provider)).build();
    return mvc.perform(
            MockMvcRequestBuilders.post("/openai/v1/chat/completions")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        .andReturn()
        .getResponse();
  }

  private OpenAIController controller(Provider provider) {
    var route = new Route("fast", List.of(new Target(provider, "real-model")));
    return new OpenAIController(new Router(List.of(route)), mapper);
  }

  private Provider sends(StreamEvent... events) {
    return provider((request, sink) -> List.of(events).forEach(sink));
  }

  private Provider provider(Script script) {
    return new Provider() {
      @Override
      public String name() {
        return "test";
      }

      @Override
      public void stream(ChatRequest request, Consumer<StreamEvent> sink) {
        received.add(request);
        script.run(request, sink);
      }
    };
  }

  private static String body(String extra) {
    return "{\"model\":\"fast\",\"stream\":true,"
        + "\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]"
        + extra
        + "}";
  }

  private JsonNode json(MockHttpServletResponse response) throws Exception {
    return mapper.readTree(response.getContentAsString());
  }

  private void assertError(MockHttpServletResponse response, int status, String code)
      throws Exception {
    assertEquals(status, response.getStatus());
    assertEquals("application/json", response.getContentType());
    assertEquals(code, json(response).path("error").path("code").stringValue());
    assertEquals("gateway_error", json(response).path("error").path("type").stringValue());
  }

  private interface Script {
    void run(ChatRequest request, Consumer<StreamEvent> sink);
  }

  private static final class BrokenOutput extends ServletOutputStream {
    @Override
    public void write(int b) throws IOException {
      throw new IOException("Broken pipe");
    }

    @Override
    public boolean isReady() {
      return true;
    }

    @Override
    public void setWriteListener(jakarta.servlet.WriteListener listener) {}
  }
}
