package ai.resourcepack.addons.cutscenes.text;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Which translation a viewer's client language picks. */
class PlaceholdersTest {
    private static Map<String, String> of(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }

    @Test
    void exactLocaleFirst() {
        Map<String, String> t = of("es", "neutral", "es_mx", "mexican", "es_es", "spain");
        assertEquals("mexican", Placeholders.pick(t, "es_mx"));
        assertEquals("spain", Placeholders.pick(t, "es_ES"));
    }

    @Test
    void thenTheLanguageAlone() {
        assertEquals("neutral", Placeholders.pick(of("es", "neutral", "es_mx", "mexican"), "es_ar"));
    }

    @Test
    void thenAnyLocaleOfTheLanguage() {
        assertEquals("brazil", Placeholders.pick(of("pt_br", "brazil", "de", "german"), "pt_pt"));
    }

    @Test
    void keysAreForgiving() {
        assertEquals("french", Placeholders.pick(of("FR-fr", "french"), "fr_fr"));
    }

    @Test
    void nothingForAnotherLanguage() {
        assertNull(Placeholders.pick(of("de", "german"), "en_us"));
        assertNull(Placeholders.pick(null, "en_us"));
        assertNull(Placeholders.pick(of("de", "german"), null));
    }
}
