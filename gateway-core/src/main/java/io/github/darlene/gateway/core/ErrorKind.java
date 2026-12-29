package io.github.darlene.gateway.core;


public enum ErrorKind {
  INVALID_REQUEST(false, false),
  MODEL_NOT_FOUND(false, false),
  GATEWAY_RATE_LIMITED(false, false),
  BUDGET_EXCEEDED(false, false),
  PROVIDER_CREDENTIALS_REJECTED(true, true),
  PROVIDER_RATE_LIMITED(true, false),
  PROVIDER_QUOTA_EXHAUSTED(true, false),
  PROVIDER_ERROR(true, true),
  PROVIDER_UNAVAILABLE(true, true),
  PROVIDER_TIMEOUT(true, true),
  CLIENT_CANCELLED(false, false)
  ;


  private final boolean tryAnotherTarget;
  private final boolean countsAgainstCircuit;

  ErrorKind(boolean tryAnotherTarget, boolean countsAgainstCircuit) {
    this.tryAnotherTarget = tryAnotherTarget;
    this.countsAgainstCircuit = countsAgainstCircuit;
  }

  public boolean tryAnotherTarget() {
    return tryAnotherTarget;
  }

  public boolean countsAgainstCircuit() {
    return countsAgainstCircuit;
  }
}
