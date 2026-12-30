package io.github.darlene.gateway.core;

import java.util.function.Consumer;

/** A model provider. Implementations translate; they never retry or choose targets. */
public interface Provider {

  String name();

  /**
   * Sends each event to the sink, and returns when the answer is over.
   *
   * <p>A failure before the first event throws a GatewayException. A failure after it is sent as a
   * Failed event.
   */
  void stream(ChatRequest request, Consumer<StreamEvent> sink);
}
