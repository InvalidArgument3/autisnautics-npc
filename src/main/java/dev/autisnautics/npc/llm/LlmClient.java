package dev.autisnautics.npc.llm;

import com.google.gson.JsonObject;

import java.util.concurrent.CompletableFuture;

/** Asks the language service for one order. Implementations never run on the server thread. */
public interface LlmClient {
    /** The give_order tool input the model answered with, or a failure carrying one short reason. */
    CompletableFuture<JsonObject> ask(Request request);
    default CompletableFuture<String> order(java.util.UUID bot, java.util.UUID owner, String text) {
        return CompletableFuture.failedFuture(new UnsupportedOperationException());
    }
}
