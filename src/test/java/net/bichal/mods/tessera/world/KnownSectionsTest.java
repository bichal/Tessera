package net.bichal.mods.tessera.world;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

class KnownSectionsTest {

    private static final class Section {
        private boolean marked;
    }

    private static List<Section> marked(ObjectArrayList<Section> sections) {
        return sections.stream().filter(section -> section.marked).toList();
    }

    /** What the game would build is the same, in the same order, whatever happens between frames. */
    @Test
    void theSameAsLookingAtThemAll() {
        for (boolean passing : new boolean[]{true, false}) {
            Random random = new Random(7);
            KnownSections known = new KnownSections(passing);
            Section[] world = new Section[400];
            for (int i = 0; i < world.length; i++) {
                world[i] = new Section();
            }
            ObjectArrayList<Section> visible = new ObjectArrayList<>();
            for (int frame = 0; frame < 20_000; frame++) {
                int event = random.nextInt(12);
                if (event == 0) { // another view, often of as many
                    int count = random.nextInt(3) == 0 ? random.nextInt(world.length) : visible.size();
                    visible.clear();
                    for (int i = 0; i < count; i++) {
                        visible.add(world[random.nextInt(world.length)]);
                    }
                } else if (event == 1) { // the game adds those it finds later
                    visible.add(world[random.nextInt(world.length)]);
                } else if (event < 5) {
                    world[random.nextInt(world.length)].marked = true;
                    known.changed();
                } else if (event == 5) { // built, which nothing tells of
                    marked(visible).forEach(section -> section.marked = random.nextBoolean());
                    if (!passing) {
                        known.changed();
                    }
                }
                assertEquals(marked(visible), marked(known.in(visible, section -> section.marked)), "frame " + frame);
            }
        }
    }

    @Test
    void aListInUseIsNotChanged() {
        KnownSections known = new KnownSections(true);
        ObjectArrayList<Section> visible = new ObjectArrayList<>();
        for (int i = 0; i < 4; i++) {
            Section section = new Section();
            section.marked = true;
            visible.add(section);
        }
        known.changed();
        ObjectArrayList<Section> found = known.in(visible, section -> section.marked);
        List<Section> before = List.copyOf(found);
        found.get(1).marked = false;
        assertEquals(3, known.in(visible, section -> section.marked).size());
        known.changed();
        known.in(visible, section -> section.marked);
        assertEquals(before, found);
    }

    /** Where nothing tells of a change, the game looks at them all, as ever. */
    @Test
    void nothingIsKeptUntilSomethingTells() {
        KnownSections known = new KnownSections(false);
        ObjectArrayList<Section> visible = new ObjectArrayList<>();
        visible.add(new Section());
        assertSame(visible, known.in(visible, section -> section.marked));
    }
}
