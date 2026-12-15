package dev.autisnautics.npc.remote;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;

/**
 * The brain process: {@code java -jar autisnautics-npc.jar --server host:port}. Needs Java 21 and nothing else, neither
 * the game nor an account. Connects to a server with the same version of the mod, thinks for its bots until it is
 * stopped, and connects again when the connection is lost.
 */
public final class BrainMain {
    private static final String SECRET = "NPC_BRAIN_SECRET";
    private static final String USAGE = """
        Thinks for the bots of a Minecraft server with the same version of this mod.

          java -jar <this jar> --server <host>:<port> [--secret-file <file>] [--threads <n>] [--name <name>]

        The secret is the content of config/autisnautics_npc-brain.secret on the server. Give it in a file, or in the
        environment variable NPC_BRAIN_SECRET; it is not taken from the command line, where other users could see it.
        --threads  how many searches to run at once (default: one less than there are processors)
        --name     what the server calls this process in its log and in /npc stats (default: the name of this computer)""";

    private BrainMain() {}

    public static void main(String[] args) throws InterruptedException {
        String server = null, file = null, name = null;
        int threads = Math.max(1, Runtime.getRuntime().availableProcessors() - 1);
        try {
            for (int i = 0; i < args.length; i += 2) {
                String v = args[i + 1];
                switch (args[i]) {
                    case "--server" -> server = v;
                    case "--secret-file" -> file = v;
                    case "--threads" -> threads = Math.max(1, Math.min(256, Integer.parseInt(v)));
                    case "--name" -> name = v;
                    default -> throw new IllegalArgumentException();
                }
            }
        } catch (RuntimeException e) {
            server = null;
        }
        int colon = server == null ? -1 : server.lastIndexOf(':');
        if (colon < 1) exit(2, USAGE);
        String host = server.substring(0, colon);
        int port = 0;
        try {
            port = Integer.parseInt(server.substring(colon + 1));
        } catch (NumberFormatException e) {
            exit(2, USAGE);
        }
        byte[] secret = null;
        try {
            String s = file != null ? Files.readString(Path.of(file)) : System.getenv(SECRET);
            if (s == null) exit(2, "No secret: use --secret-file or set " + SECRET + ".");
            secret = secret(s);
        } catch (IOException e) {
            exit(2, "Cannot use the secret: " + (e.getMessage() == null ? e.toString() : e.getMessage()));
        }
        String version = version();
        if (name == null) {
            try {
                name = InetAddress.getLocalHost().getHostName();
            } catch (IOException e) {
                name = "brain";
            }
        }
        for (int wait = 1; ; ) {
            long since = System.nanoTime();
            try (Socket s = new Socket()) {
                s.connect(new InetSocketAddress(host, port), 5000);
                Brain b = new Brain(s, secret, version, name, threads);
                say("connected to " + server + ", thinking with " + threads + " threads");
                b.run();
            } catch (Line.Refused e) {
                exit(3, "Refused: " + e.getMessage());
            } catch (IOException e) {
                say((e.getMessage() == null ? "connection lost" : e.getMessage()) + "; trying again in " + wait + " s");
            }
            if (System.nanoTime() - since > 60_000_000_000L) wait = 1;
            Thread.sleep(wait * 1000L);
            wait = Math.min(30, wait * 2);
        }
    }

    /** White space around it does not count. */
    static byte[] secret(String s) throws IOException {
        byte[] b = s.strip().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        if (b.length < Line.MIN_SECRET) throw new IOException("it has to be at least " + Line.MIN_SECRET + " characters long");
        return b;
    }

    static String version() {
        String v = BrainMain.class.getPackage().getImplementationVersion();
        return v == null ? "dev" : v;
    }

    private static void say(String s) {
        System.out.println(LocalTime.now().truncatedTo(ChronoUnit.SECONDS) + " " + s);
    }

    private static void exit(int code, String why) {
        System.err.println(why);
        System.exit(code);
    }
}
