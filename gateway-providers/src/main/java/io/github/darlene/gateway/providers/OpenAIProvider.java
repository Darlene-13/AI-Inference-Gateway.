package io.github.darlene.gateway.providers;

import io.github.darlene.gateway.core.ChatRequest;
import io.github.darlene.gateway.core.ErrorKind;
import io.github.darlene.gateway.core.GatewayException;
import io.github.darlene.gateway.core.Provider;
import io.github.darlene.gateway.core.StreamEvent;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.function.Consumer;
import java.util.stream.Stream;

/** Calls any server that speaks the OpenAI chat completions format, such as OpenAI or Ollama. */
public final class OpenAIProvider implements Provider {

  private final String name;
  private final URI endpoint;
  private final String apiKey;
  private final Duration responseTimeout;
  private final HttpClient client;
  private final JsonMapper mapper = JsonMapper.builder().build();
  private final OpenAIRequestWriter writer = new OpenAIRequestWriter(mapper);

  /** The base URL includes the version, such as http://localhost:11434/v1. The key may be null. */
  public OpenAIProvider(String name, String baseUrl, String apiKey, Duration responseTimeout, HttpClient client){
    this.name = name;
    this.endpoint = URI.create(baseUrl + "/chat/completions");
    this.apiKey = apiKey;
    this.responseTimeout = responseTimeout;
    this.client = client;
  }

  @Override
  public String name(){
    return name;
  }

  @Override
  public void stream(ChatRequest request, Consumer<StreamEvent> sink){
    HttpResponse<Stream<String>> response = send(request);
    try (Stream<String> lines = response.body()){
      if (response.statusCode() != 200){
        throw statusFailure(response.statusCode());
      }

      readReply(lines, sink);
    }
  }

  private HttpResponse<Stream<String>> send(ChatRequest request){
    try{
      return client.send(httpRequest(request), HttpResponse.BodyHandlers.ofLines());
    } catch (HttpTimeoutException e){
      throw failure(ErrorKind.PROVIDER_TIMEOUT, "provider_timeout", "The provider took too long.", e);
    } catch (IOException e){
      throw failure(ErrorKind.PROVIDER_UNAVAILABLE,
        "provider_unavailable",
        "The provider could not be reached.",
        e);
    } catch (InterruptedException e){
      Thread.currentThread().interrupt();
      throw failure(
        ErrorKind.CLIENT_CANCELLED, "client_cancelled", "The request was cancelled.", e
      );
    }
  }

  private void readReply(Stream<String> lines, Consumer<StreamEvent> sink){
    OpenAIStreamReader reader = new OpenAIStreamReader(name, mapper, sink);
    try{
      reader.read(lines.iterator());
    } catch (GatewayException failure){
      if (!reader.started()){
        throw failure;
      }
      sink.accept(new StreamEvent.Failed(failure));
    }
  }

  private HttpRequest httpRequest(ChatRequest request){
    HttpRequest.Builder builder = HttpRequest.newBuilder(endpoint)
      .timeout(responseTimeout)
      .header("Content-Type", "application/json")
      .POST(HttpRequest.BodyPublishers.ofString(writer.write(request)));
    if (apiKey != null){
      builder.header("Authorization", "Bearer " + apiKey);
    }
    return builder.build();
  }

  private GatewayException statusFailure(int status){
    ErrorKind kind = switch(status){
      case 400, 413, 422 -> ErrorKind.INVALID_REQUEST;
      case 401, 403 -> ErrorKind.PROVIDER_CREDENTIALS_REJECTED;
      case 429 -> ErrorKind.PROVIDER_RATE_LIMITED;
      case 408, 504 -> ErrorKind.PROVIDER_TIMEOUT;
      case 503 -> ErrorKind.PROVIDER_UNAVAILABLE;
      default -> ErrorKind.PROVIDER_ERROR;
    };
    return failure (
      kind, "provider_status_" + status, "The provider answered with status " + status + ".", null
    );
  }
  private GatewayException failure(ErrorKind kind, String code , String message, Throwable cause){
    return new GatewayException(kind, code, message, name, cause);
  }
}
