package io.github.darlene.gateway.app;

import io.github.darlene.gateway.core.Route;
import io.github.darlene.gateway.core.Router;
import io.github.darlene.gateway.core.Target;
import io.github.darlene.gateway.providers.OpenAIProvider;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;

@SpringBootApplication(scanBasePackages = "io.github.darlene.gateway")
public class GatewayApplication {

  public static void main(String[] args){
    SpringApplication.run(GatewayApplication.class, args);
  }

  @Bean(destroyMethod = "close")
  HttpClient httpClient(){
    return HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
  }

  @Bean
  Router router(HttpClient client){
    var ollama = new OpenAIProvider(
      "ollama",  "http://localhost:11434/v1", null, Duration.ofSeconds(60), client
    );

    return new Router(List.of(new Route("fast", List.of(new Target(ollama, "qwen2.5:0.5b")))));
  }
}
