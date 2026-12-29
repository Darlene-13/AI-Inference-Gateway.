package io.github.darlene.gateway.core;

import java.util.Objects;

public class GatewayException extends RuntimeException {

  private final ErrorKind kind;
  private final String code;
  private final String provider;

  public GatewayException(ErrorKind kind, String code, String message) {
    this(kind, code, message, null, null);
  }

  public GatewayException(
      ErrorKind kind, String code, String message, String provider, Throwable cause) {
    super(message, cause);
    this.kind = Objects.requireNonNull(kind, "kind");
    this.code = Objects.requireNonNull(code, "code");
    this.provider = provider;
  }

  public ErrorKind kind(){
    return kind;
  }
  public String code(){
    return code;
  }
  public String provider(){
    return provider;
  }
}
