package io.github.darlene.gateway.core;

import java.util.List;
import java.util.Objects;

public record Message (Role role, List<ContentPart> parts){
  public Message{
    Objects.requireNonNull(role, "role");
    parts = List.copyOf(parts);
  }
}
