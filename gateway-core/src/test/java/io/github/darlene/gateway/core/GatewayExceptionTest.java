package io.github.darlene.gateway.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import org.junit.jupiter.api.Test;

class GatewayExceptionTest {

  @Test
  void gatewayFailureHasNoProviderOrCause() {
    var error =
        new GatewayException(ErrorKind.MODEL_NOT_FOUND, "model_not_found", "No such model.");

    assertEquals(ErrorKind.MODEL_NOT_FOUND, error.kind());
    assertEquals("model_not_found", error.code());
    assertEquals("No such model.", error.getMessage());
    assertNull(error.provider());
    assertNull(error.getCause());
  }

  @Test
  void providerFailureKeepsProviderAndCause() {
    var cause = new IOException("connection reset");
    var error =
        new GatewayException(
            ErrorKind.PROVIDER_UNAVAILABLE,
            "provider_unavailable",
            "The provider is unavailable.",
            "openai",
            cause);

    assertEquals(ErrorKind.PROVIDER_UNAVAILABLE, error.kind());
    assertEquals("provider_unavailable", error.code());
    assertEquals("The provider is unavailable.", error.getMessage());
    assertEquals("openai", error.provider());
    assertSame(cause, error.getCause());
  }

  @Test
  void rejectsMissingKind() {
    assertThrows(NullPointerException.class, () -> new GatewayException(null, "code", "message"));
  }

  @Test
  void rejectsMissingCode() {
    assertThrows(
        NullPointerException.class,
        () -> new GatewayException(ErrorKind.INVALID_REQUEST, null, "message"));
  }
}
