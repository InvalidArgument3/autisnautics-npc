package dev.autisnautics.npc.llm;

import java.net.URI;
import java.util.Set;

public enum Providers {
    OPENAI("https://api.openai.com/v1/chat/completions"),
    OPENROUTER("https://openrouter.ai/api/v1/chat/completions"),
    CLAUDE_ROUTER(OPENROUTER.endpoint),
    GEMINI_LOGIN("Gemini CLI (local)"),
    GROK_LOGIN("Grok Build (local)"),
    ANTHROPIC("https://api.anthropic.com/v1/messages"),
    GEMINI("https://generativelanguage.googleapis.com/v1beta/openai/chat/completions"),
    MISTRAL("https://api.mistral.ai/v1/chat/completions"),
    XAI("https://api.x.ai/v1/chat/completions"),
    DEEPSEEK("https://api.deepseek.com/chat/completions"),
    GROQ("https://api.groq.com/openai/v1/chat/completions"),
    OLLAMA("http://127.0.0.1:11434/v1/chat/completions"),
    LM_STUDIO("http://127.0.0.1:1234/v1/chat/completions"),
    CODEX("http://127.0.0.1:19128/v1/chat/completions"), CUSTOM("");
    public final String endpoint;
    Providers(String endpoint){this.endpoint=endpoint;}
    public boolean router(){return this==OPENROUTER || this==CLAUDE_ROUTER;}
    public boolean localAccount(){return this==GEMINI_LOGIN || this==GROK_LOGIN;}
    public String cli(){
        return switch(this){
            case GEMINI_LOGIN -> "gemini";
            case GROK_LOGIN -> "grok";
            default -> throw new IllegalStateException();
        };
    }
    public static String validate(String url) {
        URI u=URI.create(url);
        if(u.getHost()==null || u.getUserInfo()!=null || u.getQuery()!=null || u.getFragment()!=null ||
            !("https".equals(u.getScheme()) || ("http".equals(u.getScheme()) &&
                Set.of("127.0.0.1","localhost","[::1]").contains(u.getHost()))) ||
            !(u.getPath().endsWith("/chat/completions") || u.getPath().endsWith("/messages")
                || u.getPath().endsWith("/models")))
            throw new IllegalArgumentException("Use HTTPS or loopback with a supported endpoint.");
        return url;
    }
    /** Resolves a validated endpoint to its inference URL, mapping trailing /models to /messages. */
    public static String inferenceEndpoint(String url) {
        String validated = validate(url);
        return validated.endsWith("/models")
            ? validated.substring(0, validated.length() - "/models".length()) + "/messages"
            : validated;
    }
}
