package net.bichal.mods.tessera;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Without Celeris the game has to start and offer it, so what the loader touches of Tessera before may not need it. */
class WithoutCelerisTest {

    private static final String TESSERA = "net.bichal.mods.tessera.", CELERIS = "net.bichal.mods.celeris.";

    /** Tessera's classes anew, in a world without Celeris. */
    private static final class Hidden extends ClassLoader {

        Hidden() {
            super(WithoutCelerisTest.class.getClassLoader());
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (name.startsWith(CELERIS)) {
                throw new ClassNotFoundException(name);
            }
            if (!name.startsWith(TESSERA)) {
                return super.loadClass(name, resolve);
            }
            synchronized (getClassLoadingLock(name)) {
                Class<?> loaded = findLoadedClass(name);
                if (loaded != null) {
                    return loaded;
                }
                try (InputStream in = getParent().getResourceAsStream(name.replace('.', '/') + ".class")) {
                    if (in == null) {
                        throw new ClassNotFoundException(name);
                    }
                    byte[] bytes = in.readAllBytes();
                    return defineClass(name, bytes, 0, bytes.length);
                } catch (IOException e) {
                    throw new ClassNotFoundException(name, e);
                }
            }
        }
    }

    @Test
    void whatTheLoaderTouchesFirstDoesNotNeedIt() throws ReflectiveOperationException {
        ClassLoader without = new Hidden();
        assertThrows(ClassNotFoundException.class, () -> Class.forName(CELERIS + "platform.Mods", true, without));
        for (String name : List.of(
                //? if fabric
                /*"TesseraFabric",*/
                "Tessera", "compat.OptionalMixins")) {
            Class<?> type = Class.forName(TESSERA + name, true, without); // verified, and its static fields made
            assertNotNull(type.getConstructors());
        }
    }
}
