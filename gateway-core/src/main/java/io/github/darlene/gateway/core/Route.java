package io.github.darlene.gateway.core;

import java.util.List;
import java.util.Objects;

public record Route (String alias, List<Target> targets) {
  public Route{
    Objects.requireNonNull(alias, "alias");
    targets = List.copyOf(targets);
    if (targets.isEmpty()){
      throw new IllegalArgumentException("Route '" + alias + "' has no targets");
    }
  }
}
