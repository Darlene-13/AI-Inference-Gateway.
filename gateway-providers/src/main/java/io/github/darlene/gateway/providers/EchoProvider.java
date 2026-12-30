package io.github.darlene.gateway.providers;

import io.github.darlene.gateway.core.*;

import java.util.function.Consumer;
import java.util.stream.Collectors;

public class EchoProvider implements Provider {

  @Override
  public String name(){
    return "echo";
  }

  @Override
  public void stream(ChatRequest request, Consumer<StreamEvent> sink){
    String answer =
      request.messages().getLast().parts().stream()
        .filter(ContentPart.Text.class::isInstance)
        .map(ContentPart.Text.class::cast)
        .map(ContentPart.Text::text)
        .collect(Collectors.joining(" "));

    String[] words = answer.split("(?<= )");

    sink.accept(new StreamEvent.Start("echo-1", request.model()));
    for (String word: words){
      sink.accept(new StreamEvent.TextDelta(word));
    }

    sink.accept(new StreamEvent.Usage(words.length, words.length));
    sink.accept(new StreamEvent.End(FinishReason.STOP));
  }


}
