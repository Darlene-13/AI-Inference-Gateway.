package io.github.darlene.gateway.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.darlene.gateway.core.Route;
import io.github.darlene.gateway.core.Router;
import io.github.darlene.gateway.core.Target;
import io.github.darlene.gateway.providers.EchoProvider;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayApplicationTest {

  @Autowired private HttpClient client;

  @Value("${local.server.port}")
  private int port;

  @Test
  void answersOverHttp() throws Exception {
    var response = post("echo");

    assertEquals(200, response.statusCode());
    assertEquals(
        "text/event-stream;charset=UTF-8",
        response.headers().firstValue("Content-Type").orElseThrow());
    assertTrue(response.body().contains("\"content\":\"hello \""), response.body());
    assertTrue(response.body().contains("\"content\":\"there\""), response.body());
    assertTrue(response.body().endsWith("data: [DONE]\n\n"), response.body());
  }

  @Test
  void anUnknownModelIsNotFound() throws Exception {
    var response = post("nope");

    assertEquals(404, response.statusCode());
    assertTrue(response.body().contains("model_not_found"), response.body());
  }

  private HttpResponse<String> post(String model) throws Exception {
    String body =
        "{\"model\":\"%s\",\"stream\":true,\"messages\":[{\"role\":\"user\",\"content\":\"hello there\"}]}"
            .formatted(model);
    var request =
        HttpRequest.newBuilder(
                URI.create("http://localhost:" + port + "/openai/v1/chat/completions"))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build();
    return client.send(request, HttpResponse.BodyHandlers.ofString());
  }

  @TestConfiguration
  static class EchoRoute {

    @Bean
    @Primary
    Router echoRouter() {
      return new Router(List.of(new Route("echo", List.of(new Target(new EchoProvider(), "echo")))));
    }
  }
}
