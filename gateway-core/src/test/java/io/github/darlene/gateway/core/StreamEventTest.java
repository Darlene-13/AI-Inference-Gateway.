package io.github.darlene.gateway.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class StreamEventTest {

  // No default branch on purpose: adding an event type must break this switch at compile time.
  private static String describe(StreamEvent event) {
    return switch (event) {
      case StreamEvent.Start(var id, var model) -> "start " + id + " " + model;
      case StreamEvent.TextDelta(var text) -> "text " + text;
      case StreamEvent.ToolCallDelta(var index, var id, var name, var fragment) ->
          "tool " + index + " " + id + " " + name + " " + fragment;
      case StreamEvent.Usage(var input, var output) -> "usage " + input + " " + output;
      case StreamEvent.End(var reason) -> "end " + reason;
      case StreamEvent.Failed(var error) -> "failed " + error.code();
    };
  }

  @Test
  void everyEventCanBeHandledWithoutADefault() {
    var error =
        new GatewayException(ErrorKind.PROVIDER_TIMEOUT, "provider_timeout", "Timed out.");
    List<StreamEvent> events =
        List.of(
            new StreamEvent.Start("msg_1", "fast"),
            new StreamEvent.TextDelta("Hi"),
            new StreamEvent.ToolCallDelta(0, "call_1", "get_weather", "{"),
            new StreamEvent.Usage(12, 34),
            new StreamEvent.End(FinishReason.STOP),
            new StreamEvent.Failed(error));

    assertEquals(
        List.of(
            "start msg_1 fast",
            "text Hi",
            "tool 0 call_1 get_weather {",
            "usage 12 34",
            "end STOP",
            "failed provider_timeout"),
        events.stream().map(StreamEventTest::describe).toList());
  }

  @Test
  void toolCallFragmentsJoinByIndex() {
    var deltas =
        List.of(
            new StreamEvent.ToolCallDelta(0, "call_1", "get_weather", "{\"city\":\"Nai"),
            new StreamEvent.ToolCallDelta(1, "call_2", "get_time", "{}"),
            new StreamEvent.ToolCallDelta(0, null, null, "robi\"}"));

    var arguments =
        deltas.stream()
            .collect(
                Collectors.groupingBy(
                    StreamEvent.ToolCallDelta::index,
                    Collectors.mapping(
                        StreamEvent.ToolCallDelta::argumentsFragment, Collectors.joining())));

    assertEquals("{\"city\":\"Nairobi\"}", arguments.get(0));
    assertEquals("{}", arguments.get(1));
  }
}
