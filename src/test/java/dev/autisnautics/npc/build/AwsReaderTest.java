package dev.autisnautics.npc.build;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.*;

class AwsReaderTest {
    private static final String HEADER = """
        header:
        version=2.11
        name=test
        size=2,3,2
        offset=0,0,0
        :endheader
        """;

    private Template read(String layers) throws IOException {
        return AwsReader.read(new BufferedReader(new StringReader((HEADER + layers).replace("\n", "\r\n"))));
    }

    @Test
    void expandsRangesAndLeavesAbsentLayersEmpty() throws IOException {
        Template t = read("# comment\nlayer: 1-2\n2x7|2\n:endlayer\n");
        assertArrayEquals(new short[]{0,0,0,0,7,7,7,7,7,7,7,7}, t.cells());
    }

    @ParameterizedTest
    @ValueSource(strings = {"2147483647x1,2", "1,2|2147483647", "1", "1,2,3", "0x1,2",
        "1|0,2", "bad,2", "-1,2", "1,2\n2x1,2", "1,2\n1,2\n1,2"})
    void rejectsInvalidRows(String rows) {
        assertThrows(IOException.class, () -> read("layer: 0\n" + rows + "\n:endlayer\n"));
    }

    @Test
    void rejectsDuplicateLayers() {
        assertThrows(IOException.class, () -> read("layer: 0\n2x1,2\n:endlayer\n".repeat(2)));
    }

    @Test
    void rejectsOutOfBoundsLayers() {
        assertThrows(IOException.class, () -> read("layer: 3\n2x1,2\n:endlayer\n"));
    }
}
