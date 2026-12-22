import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Example isolated strategy for "extend table minecraft:crafting_table 1 Table". */
class Table {
    public static void main(String[] args) throws Exception {
        if (Files.exists(Path.of("/home")) || System.getenv("NPC_BRIDGE_KEY_FILE")!=null)
            throw new IllegalStateException("Unexpected host access");
        String context=new String(System.in.readAllBytes(), StandardCharsets.UTF_8);
        if (!context.contains("minecraft:crafting_table")) throw new IllegalArgumentException();
        System.out.println("""
            {"action":"plan","skill":"table","goal":{"item":"minecraft:crafting_table","count":1},
             "steps":[{"action":"craft","item":"minecraft:crafting_table","count":1}]}
            """);
    }
}
