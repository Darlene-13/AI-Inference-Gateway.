package io.github.darlene.gateway.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

class RouterTest {

  private final List<StreamEvent> received = new ArrayList<>();

  @Test
  void sendsTheRealModelNameToTheProvider() {
    var provider = new FakeProvider("a", null);
    var router = new Router(List.of(route("fast", provider), route("smart", new FakeProvider("b", null))));
    var request =
        new ChatRequest("fast", request("fast").messages(), 100, true, Map.of("seed", 7));

    router.stream(request, received::add);

    assertEquals(
        List.of(new ChatRequest("a-model", request.messages(), 100, true, Map.of("seed", 7))),
        provider.requests);
    assertEquals(List.of(new StreamEvent.TextDelta("from a")), received);
  }

  @Test
  void triesTheNextTargetWhenTheFirstFails() {
    var broken = new FakeProvider("a", failure(ErrorKind.PROVIDER_UNAVAILABLE));
    var working = new FakeProvider("b", null);

    new Router(List.of(route("fast", broken, working))).stream(request("fast"), received::add);

    assertEquals(1, broken.requests.size());
    assertEquals("b-model", working.requests.getFirst().model());
    assertEquals(List.of(new StreamEvent.TextDelta("from b")), received);
  }

  @Test
  void stopsAtTheFirstTargetThatWorks() {
    var unused = new FakeProvider("b", null);

    new Router(List.of(route("fast", new FakeProvider("a", null), unused)))
        .stream(request("fast"), received::add);

    assertEquals(List.of(), unused.requests);
  }

  @Test
  void doesNotTryAnotherTargetWhenItCannotHelp() {
    var failure = failure(ErrorKind.INVALID_REQUEST);
    var unused = new FakeProvider("b", null);
    var router = new Router(List.of(route("fast", new FakeProvider("a", failure), unused)));

    var thrown =
        assertThrows(
            GatewayException.class, () -> router.stream(request("fast"), received::add));

    assertSame(failure, thrown);
    assertEquals(List.of(), unused.requests);
  }

  @Test
  void reportsTheLastFailureWhenEveryTargetFails() {
    var last = failure(ErrorKind.PROVIDER_TIMEOUT);
    var router =
        new Router(
            List.of(
                route(
                    "fast",
                    new FakeProvider("a", failure(ErrorKind.PROVIDER_ERROR)),
                    new FakeProvider("b", last))));

    var thrown =
        assertThrows(
            GatewayException.class, () -> router.stream(request("fast"), received::add));

    assertSame(last, thrown);
    assertEquals(List.of(), received);
  }

  @Test
  void rejectsAnUnknownAlias() {
    var router = new Router(List.of(route("fast", new FakeProvider("a", null))));

    var thrown =
        assertThrows(
            GatewayException.class, () -> router.stream(request("unknown"), received::add));

    assertEquals(ErrorKind.MODEL_NOT_FOUND, thrown.kind());
    assertEquals("The model 'unknown' does not exist.", thrown.getMessage());
  }

  @Test
  void rejectsDuplicateAliases() {
    var route = route("fast", new FakeProvider("a", null));

    assertThrows(IllegalStateException.class, () -> new Router(List.of(route, route)));
  }

  @Test
  void rejectsARouteWithoutTargets() {
    var thrown =
        assertThrows(IllegalArgumentException.class, () -> new Route("fast", List.of()));

    assertEquals("Route 'fast' has no targets", thrown.getMessage());
  }

  private static Route route(String alias, FakeProvider... providers) {
    return new Route(
        alias, List.of(providers).stream().map(p -> new Target(p, p.name() + "-model")).toList());
  }

  private static ChatRequest request(String model) {
    var hello = new Message(Role.USER, List.of(new ContentPart.Text("hello")));
    return new ChatRequest(model, List.of(hello), null, true, Map.of());
  }

  private static GatewayException failure(ErrorKind kind) {
    return new GatewayException(kind, "test_failure", "Failed on purpose.");
  }

  /** Records its requests, then either fails or answers with its own name. */
  private static final class FakeProvider implements Provider {
    private final String name;
    private final GatewayException failure;
    private final List<ChatRequest> requests = new ArrayList<>();

    private FakeProvider(String name, GatewayException failure) {
      this.name = name;
      this.failure = failure;
    }

    @Override
    public String name() {
      return name;
    }

    @Override
    public void stream(ChatRequest request, Consumer<StreamEvent> sink) {
      requests.add(request);
      if (failure != null) {
        throw failure;
      }
      sink.accept(new StreamEvent.TextDelta("from " + name));
    }
  }
}
