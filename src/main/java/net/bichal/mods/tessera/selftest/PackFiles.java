package net.bichal.mods.tessera.selftest;

import net.minecraft.client.Minecraft;
//? if >=1.21.11 {
/*import net.minecraft.resources.Identifier;
*///?} else
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;

import java.lang.reflect.Proxy;
import java.util.Map;

/** What the resource packs in use hold. */
final class PackFiles {

    private PackFiles() {
    }

    /** The files in a directory whose names end so. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    //? >=1.21.11 {
    /*static Map<Identifier, Resource> list(String directory, String end) {
    *///?} else
    static Map<ResourceLocation, Resource> list(String directory, String end) {
        ResourceManager manager = Minecraft.getInstance().getResourceManager();
        try {
            return manager.listResources(directory, id -> id.getPath().endsWith(end));
        } catch (NoSuchMethodError moved) { // from 26.3 on it takes a type of its own
            try {
                Class<?> selector = Class.forName("net.minecraft.server.packs.resources.ResourceManager$Selector");
                Object ending = Proxy.newProxyInstance(selector.getClassLoader(), new Class<?>[]{selector},
                        (proxy, method, arguments) -> arguments[0].toString().endsWith(end));
                return (Map) ResourceManager.class.getMethod("listResources", String.class, selector).invoke(manager, directory, ending);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        }
    }
}
