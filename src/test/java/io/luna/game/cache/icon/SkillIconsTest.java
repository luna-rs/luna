package io.luna.game.cache.icon;

import api.bot.webwalk.TestCache;
import io.luna.game.cache.Cache;
import io.luna.game.model.mob.Skill;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests the icons of the skills in the 377 cache.
 *
 * @author cbartram
 */
final class SkillIconsTest {

    private static Cache cache;

    private static SkillIcons icons;

    @BeforeAll
    static void openCache() throws IOException {
        TestCache.INSTANCE.require377();
        cache = new Cache();
        cache.open();
        icons = new SkillIcons(cache);
    }

    @AfterAll
    static void closeCache() {
        if (cache != null) {
            cache.close();
        }
    }

    private static int[] icon(int skill) {
        return icons.sheet().getRGB(skill * 25, 0, 25, 25, null, 0, 25);
    }

    @Test
    void sheetHasABoxForEverySkill() {
        BufferedImage sheet = icons.sheet();
        assertEquals(21, Skill.NAMES.size());
        assertEquals(525, sheet.getWidth());
        assertEquals(25, sheet.getHeight());
        assertEquals(25, SkillIcons.SIZE);
    }

    @Test
    void everySkillHasAnIconOfItsOwnOnSeeThroughGround() {
        Set<Integer> different = new HashSet<>();
        for (int skill = 0; skill < Skill.NAMES.size(); skill++) {
            int[] pixels = icon(skill);
            long drawn = Arrays.stream(pixels).filter(pixel -> pixel >>> 24 == 0xff).count();
            long empty = Arrays.stream(pixels).filter(pixel -> pixel == 0).count();
            assertEquals(pixels.length, drawn + empty, Skill.getName(skill));
            assertTrue(drawn > 60 && empty > 60, Skill.getName(skill) + " has " + drawn + " pixels");
            different.add(Arrays.hashCode(pixels));
        }
        assertEquals(Skill.NAMES.size(), different.size());
    }

    /**
     * The sheet was compared with the skills tab of the game when its checksum was written down here.
     */
    @Test
    void iconsAreInTheOrderOfTheSkills() {
        assertEquals("d87719a5", icons.version());
    }

    @Test
    void versionOnlyDependsOnTheSheet() throws IOException {
        assertEquals(icons.version(), new SkillIcons(cache).version());
    }

    @Test
    void closedCacheIsReported() {
        assertThrows(Exception.class, () -> new SkillIcons(new Cache()));
    }
}
