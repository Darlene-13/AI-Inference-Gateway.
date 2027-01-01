package io.github.darlene.gateway.http;

import io.github.darlene.gateway.core.ChatRequest;
import io.github.darlene.gateway.core.ErrorKind;
import io.github.darlene.gateway.core.GatewayException;
import io.github.darlene.gateway.core.Router;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;

@RestController
final class OpenAIController {

  private final Router router;
  private final JsonMapper mapper;
  private final OpenAIRequestReader reader;

  OpenAIController(Router router, JsonMapper mapper){
    this.router = router;
    this.mapper = mapper;
    this.reader = new OpenAIRequestReader(mapper);
  }

  @PostMapping("/openai/v1/chat/completions")
  void chat(@RequestBody String body, HttpServletResponse response){
    ChatRequest request = reader.read(body);
    if(!request.stream()){
      throw new GatewayException(
        ErrorKind.INVALID_REQUEST,
        "streaming_required",
        "Only streaming is supported for now. Set 'stream' to true."
      );
    }
    router.stream(
      request,
      new OpenAIStreamWriter(
        mapper,
        request.model(),
        wantsUsage(request),
        Instant.now().getEpochSecond(),
        data -> send(response, data)
      )
    );
  }

  @ExceptionHandler
  ResponseEntity<Map<String, Object>> handle(GatewayException error, HttpServletResponse response){
    if (response.isCommitted()){
      return null;
    }
    return ResponseEntity.status(status(error.kind()))
      .body(Map.of(
        "error",
        Map.of(
          "message", error.getMessage(),
          "type", "gateway_error",
          "code", error.code()
        )
      ));
  }

  private static void send(HttpServletResponse response, String data){
    try{
      response.setContentType("text/event-stream;charset=UTF-8");
      response.getOutputStream().write(data.getBytes(StandardCharsets.UTF_8));
      response.flushBuffer();
    } catch (IOException e){
      throw new GatewayException(
        ErrorKind.CLIENT_CANCELLED, "client_cancelled", "The client disconnected.", null, e
      );
    }
  }

  private static boolean wantsUsage(ChatRequest request){
    return request.extensions().get("stream_options") instanceof Map<?, ?> options
      && Boolean.TRUE.equals(options.get("include_usage"));
  }

  private static int status(ErrorKind kind){
    return switch(kind){
      case INVALID_REQUEST -> 400;
      case MODEL_NOT_FOUND -> 404;
      case GATEWAY_RATE_LIMITED, BUDGET_EXCEEDED, PROVIDER_RATE_LIMITED ->  429;
      case CLIENT_CANCELLED -> 499;
      case PROVIDER_CREDENTIALS_REJECTED, PROVIDER_ERROR -> 502;
      case PROVIDER_QUOTA_EXHAUSTED, PROVIDER_UNAVAILABLE -> 503;
      case PROVIDER_TIMEOUT -> 504;
    };
  }
}
