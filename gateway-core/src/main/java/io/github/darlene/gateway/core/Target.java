package io.github.darlene.gateway.core;

import java.util.Objects;

public record Target (Provider provider, String model){
  public Target{
    Objects.requireNonNull(provider, "provider");
    Objects.requireNonNull(model, "model");
  }
}
