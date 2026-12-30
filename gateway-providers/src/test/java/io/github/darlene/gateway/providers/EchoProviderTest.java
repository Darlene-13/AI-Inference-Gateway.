package io.github.darlene.gateway.providers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.darlene.gateway.core.ChatRequest;
import io.github.darlene.gateway.core.ContentPart;
import io.github.darlene.gateway.core.FinishReason;
import io.github.darlene.gateway.core.Message;
import io.github.darlene.gateway.core.Provider;
import io.github.darlene.gateway.core.Role;
import io.github.darlene.gateway.core.StreamEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class EchoProviderTest {

  private final Provider provider = new EchoProvider();

  @Test
  void streamsTheAnswerWordByWord() {
    assertEquals(
        List.of(
            new StreamEvent.Start("echo-1", "fast"),
            new StreamEvent.TextDelta("hello "),
            new StreamEvent.TextDelta("from "),
            new StreamEvent.TextDelta("Nairobi"),
            new StreamEvent.Usage(3, 3),
            new StreamEvent.End(FinishReason.STOP)),
        collect(request(user(new ContentPart.Text("hello from Nairobi")))));
  }

  @Test
  void repeatsOnlyTheTextOfTheLastMessage() {
    var events =
        collect(
            request(
                user(new ContentPart.Text("ignored")),
                user(new ContentPart.ToolResult("call_1", "ignored"), new ContentPart.Text("hi"))));

    assertEquals(new StreamEvent.TextDelta("hi"), events.get(1));
    assertEquals(4, events.size());
  }

  @Test
  void stopsWhenTheSinkFails() {
    var disconnected = new IllegalStateException("client disconnected");
    var received = new ArrayList<StreamEvent>();

    var thrown =
        assertThrows(
            IllegalStateException.class,
            () ->
                provider.stream(
                    request(user(new ContentPart.Text("one two three"))),
                    event -> {
                      received.add(event);
                      if (received.size() == 2) {
                        throw disconnected;
                      }
                    }));

    assertSame(disconnected, thrown);
    assertEquals(2, received.size());
  }

  private List<StreamEvent> collect(ChatRequest request) {
    var events = new ArrayList<StreamEvent>();
    provider.stream(request, events::add);
    return events;
  }

  private static Message user(ContentPart... parts) {
    return new Message(Role.USER, List.of(parts));
  }

  private static ChatRequest request(Message... messages) {
    return new ChatRequest("fast", List.of(messages), null, true, Map.of());
  }
}
