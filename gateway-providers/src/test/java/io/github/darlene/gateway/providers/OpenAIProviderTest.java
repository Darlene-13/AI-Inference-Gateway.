package io.github.darlene.gateway.providers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import io.github.darlene.gateway.core.ChatRequest;
import io.github.darlene.gateway.core.ContentPart;
import io.github.darlene.gateway.core.ErrorKind;
import io.github.darlene.gateway.core.FinishReason;
import io.github.darlene.gateway.core.GatewayException;
import io.github.darlene.gateway.core.Message;
import io.github.darlene.gateway.core.Provider;
import io.github.darlene.gateway.core.Role;
import io.github.darlene.gateway.core.StreamEvent;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class OpenAIProviderTest {

  private static final String HELLO =
      """
      data: {"id":"c1","model":"llama","choices":[{"delta":{"content":"Hello"}}]}

      """;
  private static final String STOP =
      """
      data: {"choices":[{"delta":{},"finish_reason":"stop"}]}

      data: [DONE]

      """;

  private final List<StreamEvent> received = new ArrayList<>();
  private final HttpClient client = HttpClient.newHttpClient();
  private final ExecutorService serverThreads = Executors.newVirtualThreadPerTaskExecutor();
  private HttpServer server;

  @BeforeEach
  void startServer() throws IOException {
    server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.setExecutor(serverThreads);
    server.start();
  }

  @AfterEach
  void stopServer() {
    server.stop(0);
    serverThreads.shutdownNow();
    client.shutdownNow();
  }

  @Test
  void streamsAReply() {
    var method = new AtomicReference<String>();
    var key = new AtomicReference<String>();
    var body = new AtomicReference<String>();
    serve(
        exchange -> {
          method.set(exchange.getRequestMethod());
          key.set(exchange.getRequestHeaders().getFirst("Authorization"));
          body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
          reply(exchange, 200, HELLO + STOP);
        });

    provider("secret").stream(request(), received::add);

    assertEquals("POST", method.get());
    assertEquals("Bearer secret", key.get());
    assertTrue(body.get().contains("\"model\":\"llama\""), body.get());
    assertEquals(
        List.of(
            new StreamEvent.Start("c1", "llama"),
            new StreamEvent.TextDelta("Hello"),
            new StreamEvent.End(FinishReason.STOP)),
        received);
  }

  @Test
  void sendsNoAuthorizationWithoutAKey() {
    var key = new AtomicReference<>("not called");
    serve(
        exchange -> {
          key.set(exchange.getRequestHeaders().getFirst("Authorization"));
          reply(exchange, 200, HELLO + STOP);
        });

    provider(null).stream(request(), received::add);

    assertNull(key.get());
  }

  @ParameterizedTest
  @CsvSource({
    "400, INVALID_REQUEST",
    "413, INVALID_REQUEST",
    "422, INVALID_REQUEST",
    "401, PROVIDER_CREDENTIALS_REJECTED",
    "403, PROVIDER_CREDENTIALS_REJECTED",
    "404, PROVIDER_ERROR",
    "408, PROVIDER_TIMEOUT",
    "429, PROVIDER_RATE_LIMITED",
    "500, PROVIDER_ERROR",
    "503, PROVIDER_UNAVAILABLE",
    "504, PROVIDER_TIMEOUT",
  })
  void translatesErrorStatuses(int status, ErrorKind expected) {
    serve(exchange -> reply(exchange, status, "{\"error\":\"account 123 is suspended\"}"));

    var failure = streamFailure(provider(null));

    assertEquals(expected, failure.kind());
    assertEquals("provider_status_" + status, failure.code());
    assertEquals("The provider answered with status " + status + ".", failure.getMessage());
  }

  @Test
  void reportsAProviderThatCannotBeReached() {
    var provider = provider(null);
    server.stop(0);

    assertEquals(ErrorKind.PROVIDER_UNAVAILABLE, streamFailure(provider).kind());
  }

  @Test
  void reportsAProviderThatIsTooSlow() {
    var release = new CountDownLatch(1);
    serve(
        exchange -> {
          try {
            release.await();
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
          }
          exchange.close();
        });

    try {
      assertEquals(
          ErrorKind.PROVIDER_TIMEOUT,
          streamFailure(provider(null, Duration.ofMillis(200))).kind());
    } finally {
      release.countDown();
    }
  }

  @Test
  void throwsWhenTheReplyEndsBeforeAnyEvent() {
    serve(exchange -> reply(exchange, 200, ""));

    assertEquals("provider_stream_interrupted", streamFailure(provider(null)).code());
  }

  @Test
  void sendsFailedWhenTheConnectionDropsAfterTheFirstEvent() {
    serve(
        exchange -> {
          // Promise more bytes than are sent, then drop the connection.
          exchange.sendResponseHeaders(200, 10_000);
          exchange.getResponseBody().write(HELLO.getBytes(StandardCharsets.UTF_8));
          exchange.getResponseBody().flush();
          exchange.close();
        });

    provider(null).stream(request(), received::add);

    assertEquals(new StreamEvent.TextDelta("Hello"), received.get(1));
    var failed = assertInstanceOf(StreamEvent.Failed.class, received.getLast());
    assertEquals("provider_stream_interrupted", failed.error().code());
    assertInstanceOf(UncheckedIOException.class, failed.error().getCause());
    assertEquals(3, received.size());
  }

  @Test
  void stopsWhenTheClientDisconnects() {
    serve(exchange -> reply(exchange, 200, HELLO + STOP));
    var disconnected = new UncheckedIOException(new IOException("client disconnected"));

    var thrown =
        assertThrows(
            UncheckedIOException.class,
            () ->
                provider(null)
                    .stream(
                        request(),
                        event -> {
                          received.add(event);
                          throw disconnected;
                        }));

    assertSame(disconnected, thrown);
    assertEquals(1, received.size());
  }

  @Test
  void reportsCancellationAndKeepsTheInterrupt() {
    serve(exchange -> reply(exchange, 200, HELLO + STOP));
    Thread.currentThread().interrupt();

    GatewayException failure;
    boolean interrupted;
    try {
      failure = streamFailure(provider(null));
    } finally {
      interrupted = Thread.interrupted(); // also clears it, so other tests are not affected
    }

    assertEquals(ErrorKind.CLIENT_CANCELLED, failure.kind());
    assertTrue(interrupted);
  }

  private void serve(HttpHandler handler) {
    server.createContext("/v1/chat/completions", handler);
  }

  private Provider provider(String apiKey) {
    return provider(apiKey, Duration.ofSeconds(10));
  }

  private Provider provider(String apiKey, Duration timeout) {
    var address = server.getAddress();
    var baseUrl = "http://" + address.getAddress().getHostAddress() + ":" + address.getPort() + "/v1";
    return new OpenAIProvider("test", baseUrl, apiKey, timeout, client);
  }

  private GatewayException streamFailure(Provider provider) {
    var failure =
        assertThrows(
            GatewayException.class, () -> provider.stream(request(), received::add));
    assertEquals("test", failure.provider());
    assertEquals(List.of(), received);
    return failure;
  }

  private static ChatRequest request() {
    var hello = new Message(Role.USER, List.of(new ContentPart.Text("hello")));
    return new ChatRequest("llama", List.of(hello), null, true, Map.of());
  }

  private static void reply(HttpExchange exchange, int status, String body) throws IOException {
    try (exchange) {
      byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
      exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
      exchange.getResponseBody().write(bytes);
    }
  }
}
