//? if neoforge {
package net.bichal.mods.tessera.datagen.lang;

import net.minecraft.data.PackOutput;

public class EsEsLanguageProvider extends LanguageProvider {

    public EsEsLanguageProvider(PackOutput output) {
        super(output, "es_es");
    }

    @Override
    protected void addTranslations() {
        // Mod y título
        add("modmenu.name.tessera", "Tessera");
        add("modmenu.description.tessera", "Motor nativo de optimización de VRAM y compresión de texturas a BC7 en GPU.");

        // Títulos de pantalla de configuración requeridos por NeoForge
        add("tessera.configuration.title", "Configuración de Tessera");
        add("tessera.configuration.section.tessera.client.toml", "Configuración de Cliente de Tessera");
        add("tessera.configuration.section.tessera.client.toml.title", "Configuración de Cliente de Tessera");

        // Categorías (Título, Tooltip y Botones de submenú)
        addConfigCategory("compression", "Compresión", "Ajustes de compresión nativa BC7 y congelación de animaciones.", "Ajustes de Compresión");
        addConfigCategory("memory", "Memoria", "Memoria que el juego retiene sin usarla.", "Ajustes de Memoria");
        addConfigCategory("animations", "Animaciones", "Cuánta memoria pueden usar las texturas animadas y dónde se guardan sus frames.", "Ajustes de Animaciones");
        addConfigCategory("vramBudget", "Límite de VRAM", "Cuánta VRAM puede usar Tessera para los atlas comprimidos y el banco de frames de animación.", "Ajustes de Límite de VRAM");
        addConfigCategory("cache", "Caché", "Ajustes de la ubicación del almacenamiento en disco.", "Ajustes de Caché");
        addConfigCategory("debug", "Depuración", "Ajustes de visualización e información avanzada en la pantalla F3.", "Ajustes de Depuración");

        // Opciones de Compresión
        addConfigOption("compressionQuality", "Calidad de Compresión",
                "Preajuste de calidad BC7 (0: Más rápido a 8: Máxima fidelidad). Los valores altos solo hacen más lento el primer arranque: el resultado se guarda en la caché de disco. El 8 tarda varias veces más que el valor por defecto a cambio de una mejora pequeña.");
        addConfigOption("disableNativeCompression", "Desactivar Compresión Nativa",
                "Fuerza el comportamiento RGBA vanilla aunque la compresión BC7 esté soportada por la GPU.");

        addConfigOption("compressAnimatedAtlases", "Comprimir Atlas Animados",
                "Comprime también los atlas con texturas animadas, como el de bloques: cada frame se codifica una vez. Desactivado los deja en RGBA8888. Se ignora si Kerria está instalado.");

        addConfigOption("gpuCompression", "Compresión por GPU (Experimental)",
                "EXPERIMENTAL: codifica BC7 en la GPU en vez de en la CPU. Necesita OpenGL 4.3 (no disponible en macOS). Puede verse peor, dar tirones o cerrar el juego con algunos drivers; Tessera la comprueba al arrancar y sigue en la CPU si la comprobación falla. También guarda los frames de las animaciones en la VRAM (hasta 64 MB por atlas, o el doble de la memoria de animaciones si es más) y los copia en la GPU en vez de subirlos en cada tick. F3 muestra cuál se está usando.");

        addConfigOption("compressGuiAtlas", "Comprimir Atlas de la GUI (Experimental)",
                "EXPERIMENTAL: comprime también el atlas de la GUI (iconos, barra rápida, punto de mira), alrededor de 1 MB en vanilla y mucho más con paquetes de recursos grandes. Los píxeles transparentes se escriben para que se decodifiquen exactamente a cero y el punto de mira quede limpio; algunos bordes de iconos pueden perder algo de detalle de color. Solo formatos BC.");

        addConfigOption("highQualityOpaqueAtlases", "Atlas Opacos en Alta Calidad",
                "Guarda los atlas sin transparencia parcial (los cuadros, por ejemplo) en el formato grande: colores más fieles por el doble de su memoria de vídeo, que sigue siendo la cuarta parte de la de vanilla.");

        addConfigOption("compressLooseTextures", "Comprimir Texturas Fuera de Atlas (Experimental)",
                "EXPERIMENTAL: comprime también las texturas de las entidades y el panorama del menú principal, a partir de 128x128, unos segundos después de cargarse. Ocupan la cuarta parte de su memoria de vídeo: 18 MB menos en vanilla y cientos con un paquete de alta resolución. No toca las texturas que escribe un mod ni las que no quedarían igual.");

        // Opciones de Memoria
        addConfigOption("releaseSpriteMipmaps", "Liberar Mipmaps de Sprites",
                "Libera los niveles de mipmap que el juego guarda en la RAM de cada sprite después de subir su atlas: 2,5 MB en vanilla y 23 MB con un paquete de bloques de 128x. Los sprites animados conservan los suyos.");
        addConfigOption("releaseSpriteImages", "Liberar Imágenes de Sprites",
                "Libera también las imágenes a tamaño completo, salvo las de los objetos: 9 MB más en vanilla y 70 MB con un paquete de 128x. Algunos mods las leen después de la carga y fallan o cierran el juego sin ellas. Pruébalo con los tuyos.");
        addConfigOption("trimAtlases", "Recortar Atlas (Experimental)",
                "EXPERIMENTAL: recorta la parte vacía de los atlas. El juego solo duplica su tamaño, así que hasta la mitad puede estar vacía: con un paquete de 128x esto ahorra la mitad de la memoria de vídeo del atlas de bloques. Puede que un mod o un shader no espere un atlas cuyo tamaño no es potencia de dos.");

        // Opciones de Animaciones
        addConfigOption("animationMemoryMb", "Memoria de Animaciones (MB)",
                "Memoria que pueden ocupar los pasos de mezcla de las texturas animadas de un atlas. Las texturas vanilla conservan todos los pasos con cualquier valor. Los paquetes de alta resolución se mezclan en menos pasos para no pasarse: uno de 128x necesita unos 100 para conservarlos todos. Un valor mayor gasta esa RAM de más y alarga el primer arranque.");
        addConfigOption("animationFramesInVram", "Frames de Animación en VRAM (Experimental)",
                "EXPERIMENTAL: guarda los frames de las animaciones en la memoria de vídeo y los copia en la GPU en vez de subirlos en cada tick. Necesita OpenGL 4.3 (no disponible en macOS) y hasta 64 MB de VRAM por atlas, o el doble de la memoria de animaciones si es más. Que sea más rápido depende del driver.");

        // Opciones de Límite de VRAM
        addConfigOption("vramBudgetTargetMb", "Límite de VRAM (MB)",
                "VRAM que puede usar Tessera para los atlas comprimidos y el banco de frames de animación. El banco de frames solo crece dentro de él; un atlas que lo supere se comprime igualmente (sin comprimir ocuparía más), con un aviso en el registro. Se ignora con el Límite Automático activado si la GPU informa de su VRAM.");
        addConfigOption("vramBudgetAuto", "Límite Automático",
                "Calcula el límite a partir de la GPU: tres cuartas partes de su VRAM dedicada (NVIDIA) o de la VRAM libre al arrancar (AMD). Si el driver no la indica, se usa el valor de Límite de VRAM.");

        // Opciones de Caché
        addConfigOption("cacheDirectory", "Directorio de Caché",
                "Nombre de la carpeta donde se almacenan en disco los bloques comprimidos en BC7.");

        // Opciones de Depuración
        addConfigOption("showExtendedDebugBreakdown", "Mostrar Desglose Avanzado de Atlas",
                "Muestra el desglose detallado per-atlas y per-bucket en la pantalla de depuración F3.");

        // Teclas y mensajes Debug
        // Botones de la pantalla de ajustes (Fabric)
        add("tessera.configuration.undo", "Deshacer cambios");
        add("tessera.configuration.reset", "Restablecer valor por defecto");
        add("tessera.configuration.undoAll", "Deshacer cambios");
        add("tessera.configuration.resetAll", "Restablecer valores");

        add("key.categories.tessera", "Tessera");
        add("key.tessera.toggle_extended_debug", "Alternar Información Avanzada de Atlas");
        add("tessera.debug.advanced_atlas_info", "Info avanzada de atlas: %s");

        // Pantalla Debug
        add("tessera.overlay.vram_saved", "VRAM Ahorrada: %s MB (BC7 Activo)");
        // Minisculas para coincidir con el vanilla
        add("debug.state.hidden", "ocultado");
        add("debug.state.shown", "mostrado");
    }
}
//?}
