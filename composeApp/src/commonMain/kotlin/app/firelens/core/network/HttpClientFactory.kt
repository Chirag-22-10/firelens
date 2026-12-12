package app.firelens.core.network

import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout

expect fun createHttpEngine(): HttpClientEngine

fun createHttpClient(engine: HttpClientEngine = createHttpEngine()): HttpClient = HttpClient(engine) {
    expectSuccess = false
    install(HttpTimeout) {
        connectTimeoutMillis = 15_000
        socketTimeoutMillis = 60_000
        requestTimeoutMillis = 90_000
    }
}
