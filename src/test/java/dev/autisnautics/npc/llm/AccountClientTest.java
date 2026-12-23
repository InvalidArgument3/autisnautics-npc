package dev.autisnautics.npc.llm;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class AccountClientTest {
    @TempDir Path root;

    @BeforeAll static void requireLinux(){
        Assumptions.assumeTrue(System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("linux"));
    }

    private Path fake(Providers provider,String output) throws Exception {
        var home=root.resolve(provider.cli());
        Files.createDirectories(home.resolve("work"));
        var cli=Files.createDirectories(home.resolve(".local/bin")).resolve(provider.cli());
        Files.writeString(cli,"""
            #!/bin/sh
            set -eu
            test "$PWD" = "$HOME/work"
            test -z "${NPC_LLM_KEY:-}${XAI_API_KEY:-}${GEMINI_API_KEY:-}"
            printf '%s\\n' "$@" > args
            cat > prompt
            """+"echo '"+output+"'\n");
        assertTrue(cli.toFile().setExecutable(true));
        return home.resolve("work");
    }

    private Request question(){
        return new Request(UUID.randomUUID(),UUID.randomUUID(),"NPC","Idle",0,0,0,20,Map.of(),
            List.of(),List.of("stay $(touch injected)"),List.of(),null);
    }

    @Test void bothAccountTransportsKeepDataOffCommandLine() throws Exception {
        for(var p:List.of(Providers.GEMINI_LOGIN,Providers.GROK_LOGIN)){
            boolean google=p==Providers.GEMINI_LOGIN;
            var dir=fake(p,google?"{\"response\":\"{\\\"action\\\":\\\"stay\\\"}\"}":"{\"action\":\"stay\"}");
            var budget=new LlmBudget(50000,2,1);
            var client=new AccountClient(p,"auto",budget,root);
            var req=question();
            assertEquals("stay",client.ask(req).get(5,TimeUnit.SECONDS).get("action").getAsString());
            assertTrue(budget.tokensToday()>0);
            assertThrows(ExecutionException.class,()->client.ask(req).get(5,TimeUnit.SECONDS));
            var args=Files.readString(dir.resolve("args"));
            assertTrue(args.contains(google?"--admin-policy":"--no-subagents"));
            assertFalse(args.contains("injected"));
            assertTrue(Files.readString(dir.resolve("prompt")).contains("$(touch injected)"));
            assertFalse(Files.exists(dir.resolve("injected")));
            if(google)assertTrue(Files.readString(dir.getParent().resolve("deny.toml")).contains("deny"));
        }
    }
    @Test void errorsAndBadRepliesStayLocal() throws Exception {
        fake(Providers.GROK_LOGIN,"provider-private-error");
        var budget=new LlmBudget(50000,5,5);
        var client=new AccountClient(Providers.GROK_LOGIN,"auto",budget,root);
        var error=assertThrows(ExecutionException.class,()->client.ask(question()).get(5,TimeUnit.SECONDS));
        assertFalse(error.toString().contains("provider-private-error"));
        assertThrows(IllegalArgumentException.class,()->new AccountClient(Providers.GROK_LOGIN,"--tools",budget,root));
        assertThrows(IllegalArgumentException.class,()->new AccountClient(Providers.CUSTOM,"auto",budget,root));
        assertTrue(Providers.CLAUDE_ROUTER.router());
        assertEquals(Providers.OPENROUTER.endpoint,Providers.CLAUDE_ROUTER.endpoint);
    }
}
