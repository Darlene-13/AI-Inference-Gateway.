package io.github.darlene.gateway.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class MessageTest {

  @Test
  void keepsPartsInOrder() {
    var text = new ContentPart.Text("Checking the weather.");
    var call = new ContentPart.ToolCall("call_1", "get_weather", "{\"city\":\"Nairobi\"}");

    var message = new Message(Role.ASSISTANT, List.of(text, call));

    assertEquals(Role.ASSISTANT, message.role());
    assertEquals(List.of(text, call), message.parts());
  }

  @Test
  void isNotAffectedByLaterChangesToTheList() {
    var parts = new ArrayList<ContentPart>(List.of(new ContentPart.Text("hello")));
    var message = new Message(Role.USER, parts);

    parts.clear();

    assertEquals(List.of(new ContentPart.Text("hello")), message.parts());
    assertThrows(UnsupportedOperationException.class, () -> message.parts().clear());
  }

  @Test
  void rejectsMissingRole() {
    assertThrows(NullPointerException.class, () -> new Message(null, List.of()));
  }
}
