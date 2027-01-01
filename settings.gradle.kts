rootProject.name = "inference-gateway"

dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}

include("gateway-core")
include("gateway-providers")
include("gateway-http")
include("gateway-app")
