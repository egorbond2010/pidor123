package com.saturnx.chatmod.detect;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LocalDetectorHeuristicsTest {

    @Test
    void detectsCapsWithoutModelInit() {
        LocalDetector.LocalResult result = LocalDetector.check("PlayerOne", "ЭТО ОЧЕНЬ ГРОМКОЕ СООБЩЕНИЕ");

        assertNotNull(result, "Caps message should be detected by heuristic rules");
        assertEquals("Капс", result.category());
        assertTrue(result.command().contains("/tempmute PlayerOne"));
    }
}
