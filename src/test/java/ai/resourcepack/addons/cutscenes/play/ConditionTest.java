package ai.resourcepack.addons.cutscenes.play;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A branch's condition language, on a viewer whose facts are written down here. */
class ConditionTest {
    private static final Map<String, String> PLACEHOLDERS = Map.of(
            "%vault_eco_balance%", "1,250.50",
            "%player_level%", "7",
            "%rank%", "Gold Member",
            "%flag%", "true");
    private static final Set<String> HAS = Set.of("perm:vip", "tag:met_king", "seen:intro", "world:world", "holding:minecraft:diamond");

    private static final Condition.Facts FACTS = new Condition.Facts() {
        @Override
        public boolean has(String kind, String arg) {
            return HAS.contains(kind + ":" + arg);
        }

        @Override
        public String fill(String text) {
            String out = text;
            for (Map.Entry<String, String> e : PLACEHOLDERS.entrySet()) out = out.replace(e.getKey(), e.getValue());
            return out;
        }
    };

    private static boolean t(String expr) {
        return Condition.test(expr, FACTS);
    }

    @Test
    void prefixedTests() {
        assertTrue(t("perm:vip"));
        assertFalse(t("perm:admin"));
        assertTrue(t("tag:met_king"));
        assertTrue(t("seen:intro"));
        assertFalse(t("seen:ending"));
        assertTrue(t("world:world"));
        assertTrue(t("holding:minecraft:diamond"));
    }

    @Test
    void comparisons() {
        assertTrue(t("%vault_eco_balance% >= 100"));
        assertTrue(t("%vault_eco_balance% > 1250"));
        assertFalse(t("%vault_eco_balance% < 1000"));
        assertTrue(t("%player_level% == 7"));
        assertTrue(t("%player_level% != 8"));
        assertTrue(t("%player_level% <= 7"));
        assertTrue(t("%rank% == 'gold member'"));
        assertTrue(t("%rank% contains gold"));
        assertFalse(t("%rank% contains silver"));
        // Text has no order.
        assertFalse(t("%rank% > abc"));
    }

    @Test
    void logic() {
        assertTrue(t("perm:vip && %player_level% > 5"));
        assertFalse(t("perm:vip && %player_level% > 10"));
        assertTrue(t("perm:admin || tag:met_king"));
        assertTrue(t("!perm:admin"));
        assertFalse(t("!perm:vip"));
        assertTrue(t("!(perm:admin || seen:ending) && seen:intro"));
        assertTrue(t("(perm:admin && seen:intro) || (tag:met_king && %player_level% >= 7)"));
        // && binds tighter than ||.
        assertTrue(t("perm:vip || perm:admin && seen:ending"));
    }

    @Test
    void valuesStandingAlone() {
        assertTrue(t("%flag%"));
        assertTrue(t("%player_level%"));
        assertFalse(t("0"));
        assertFalse(t("%rank%"));
    }

    @Test
    void brokenOnesAreFalse() {
        assertFalse(t(""));
        assertFalse(t("   "));
        assertFalse(t("(perm:vip"));
        assertFalse(t("perm:vip &&"));
        assertFalse(t("perm:vip )"));
        assertFalse(t(null));
    }
}
