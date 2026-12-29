package io.github.darlene.gateway.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ErrorKindTest {

  @ParameterizedTest(name = "{0}: try another target = {1}, counts against circuit = {2}")
  @CsvSource({
    "INVALID_REQUEST,               false, false",
    "MODEL_NOT_FOUND,               false, false",
    "GATEWAY_RATE_LIMITED,          false, false",
    "BUDGET_EXCEEDED,               false, false",
    "PROVIDER_CREDENTIALS_REJECTED, true,  true",
    "PROVIDER_RATE_LIMITED,         true,  false",
    "PROVIDER_QUOTA_EXHAUSTED,      true,  false",
    "PROVIDER_ERROR,                true,  true",
    "PROVIDER_UNAVAILABLE,          true,  true",
    "PROVIDER_TIMEOUT,              true,  true",
    "CLIENT_CANCELLED,              false, false",
  })
  void matchesTheErrorModel(String name, boolean tryAnotherTarget, boolean countsAgainstCircuit) {
    ErrorKind kind = ErrorKind.valueOf(name);

    assertEquals(tryAnotherTarget, kind.tryAnotherTarget(), "tryAnotherTarget");
    assertEquals(countsAgainstCircuit, kind.countsAgainstCircuit(), "countsAgainstCircuit");
  }

  @Test
  void hasExactlyTheKindsInTheErrorModel() {
    assertEquals(11, ErrorKind.values().length);
  }
}
