package io.github.darlene.gateway.core;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;

public final class Router {

  private final Map<String, Route> routes;

  public Router(List<Route> routes){
    this.routes = routes.stream().collect(Collectors.toUnmodifiableMap(Route::alias, Function.identity()));
  }

  public void stream(ChatRequest request, Consumer<StreamEvent> sink){
    GatewayException lastFailure = null;

    for (Target target :findRoute(request.model()).targets()){
      try{
        target.provider().stream(request.withModel(target.model()), sink);
        return;
      } catch (GatewayException failure){
        if (!failure.kind().tryAnotherTarget()){
          throw failure;
        }
        lastFailure = failure;
      }
    }
    throw lastFailure;
  }

  private Route findRoute(String alias){
    Route route = routes.get(alias);
    if(route == null){
      throw new GatewayException(
        ErrorKind.MODEL_NOT_FOUND,
        "model_not_found",
        "The model '" + alias + "' does not exist."
      );
    }
    return route;
  }
}
