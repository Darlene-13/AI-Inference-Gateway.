package io.github.darlene.gateway.http;

import io.github.darlene.gateway.core.*;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.*;

final class OpenAIRequestReader {
  private static final Set<String> KNOWN_FIELDS = Set.of(
    "model",
    "messages",
    "max_tokens",
    "max_completion_tokens",
    "stream"
  );

  private final JsonMapper mapper;

  OpenAIRequestReader(JsonMapper mapper){
    this.mapper = mapper;
  }
  ChatRequest read(String json){
    JsonNode body = parse(json);
    List<Message> messages = new ArrayList<>();
    for (JsonNode message : body.path("messages")){
      messages.add(readMessage(message));
    }

    return new ChatRequest(
      text(body.path("model")),
      messages,
      readMaxTokens(body),
      body.path("stream").asBoolean(false),
      readExtensions(body)
    );
  }

  private JsonNode parse(String json){
    try{
      JsonNode body = mapper.readTree(json);
      if (body.isObject()){
        return body;
      }
    } catch (JacksonException e){
    }
    throw invalid("invalid_json", "The request body must be a JSON object.");
  }


  private Message readMessage(JsonNode message){
    Role role = readRole(text(message.path("role")));

    List<ContentPart> parts = new ArrayList<>();

    if (role == Role.TOOL){
      String content = String.join("", readTexts(message.path("content")));
      parts.add(new ContentPart.ToolResult(text(message.path("tool_call_id")), content));
      return new Message(role, parts);
    }

    readTexts(message.path("content")).forEach(text -> parts.add(new ContentPart.Text(text)));
    for(JsonNode call :message.path("tool_calls")){
      JsonNode function = call.path("function");
      parts.add(
        new ContentPart.ToolCall(
          text(call.path("id")),
          text(function.path("name")),
          text(function.path("arguments"))
        )
      );
    }

    return new Message(role, parts);
  }

  private static Role readRole(String role){
    return switch(role){
      case "system", "developer" -> Role.SYSTEM;
      case "user" -> Role.USER;
      case "assistant" ->Role.ASSISTANT;
      case "tool" -> Role.TOOL;
      default -> throw invalid("invalid_role", "Unknown message role: '" + role + "'.");
    };
  }


  private static List<String> readTexts(JsonNode content){
    if (content.isString()){
      return List.of(content.stringValue());
    }
    List<String> texts = new ArrayList<>();
    for(JsonNode part: content){
      String type = text(part.path("type"));
      if(!type.equals("text")){
        throw invalid("unsupported_content", "Unsupported content type: '" + type + "'.");
      }
      texts.add(text(part.path("text")));
    }

    return texts;
  }

  private static Integer readMaxTokens(JsonNode body){
    JsonNode value = body.hasNonNull("max_completion_tokens") ? body.path("max_completion_tokens") :body.path("max_tokens");
    if (value.isMissingNode() || value.isNull()){
      return null;
    }
    if (!value.canConvertToInt() || !value.isIntegralNumber()){
      throw invalid("invalid_max_tokens", "Max tokens must be a whole number.");
    }
    return value.intValue();
  }

  private Map<String, Object> readExtensions(JsonNode body){
    Map<String, Object> extensions = new LinkedHashMap<>();
    for(Map.Entry<String, JsonNode> field :body.properties()){
      if(!KNOWN_FIELDS.contains(field.getKey())){
        extensions.put(field.getKey(), mapper.convertValue(field.getValue(), Object.class));
      }
    }

    return extensions;
  }

  private static String text(JsonNode node){
    return node.isString() ? node.stringValue() : "";
  }
  private static GatewayException invalid(String code, String message){
    return new GatewayException(ErrorKind.INVALID_REQUEST, code, message);
  }
}
