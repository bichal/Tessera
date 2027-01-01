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
        addCategory("compression", "Compresión", "Qué texturas se comprimen y con cuánta calidad.", "Ajustes de Compresión");
        addCategory("memory", "Memoria", "Memoria que el juego retiene sin usarla.", "Ajustes de Memoria");
        addCategory("animations", "Animaciones", "Cómo se mueven las texturas animadas una vez comprimidas y la memoria que cuesta.", "Ajustes de Animaciones");
        addCategory("mipmaps", "Mipmaps", "Las versiones pequeñas de las texturas que se dibujan de lejos.", "Ajustes de Mipmaps");
        addCategory("filtering", "Filtrado de Texturas", "Cómo leen los shaders las texturas de los bloques, y las de las criaturas con sus mipmaps.", "Ajustes de Filtrado de Texturas");
        add("tessera.configuration.quality", "Mipmaps");
        add("tessera.configuration.quality.tooltip", "Las versiones más pequeñas de las texturas que se dibujan de lejos.");
        add("tessera.configuration.cacheAndDebug", "Caché y F3");
        add("tessera.configuration.cacheAndDebug.tooltip", "Dónde se guardan en disco las texturas comprimidas y qué muestra la pantalla F3.");
        addCategory("surfaces", "Superficie de los Bloques", "Profundidad, variedad y bordes suaves para las texturas de los bloques.", "Ajustes de Superficie de los Bloques");
        addCategory("world", "Dibujo del Mundo", "Cómo se dibujan las secciones del mundo.", "Ajustes del Dibujo del Mundo");
        addCategory("vramBudget", "Límite de VRAM", "Cuánta VRAM puede usar Tessera para los atlas comprimidos y el banco de frames de animación.", "Ajustes de Límite de VRAM");
        add("tessera.configuration.gpu", "Rendimiento y VRAM");
        add("tessera.configuration.gpu.tooltip", "Cómo se dibuja el mundo, codificación en la GPU y cuánta memoria suya puede usar Tessera.");
        addCategory("cache", "Caché", "Ajustes de la ubicación del almacenamiento en disco.", "Ajustes de Caché");
        addCategory("debug", "Depuración", "Ajustes de visualización e información avanzada en la pantalla F3.", "Ajustes de Depuración");

        // Opciones de Compresión
        // Groups of options in Sodium's video settings
        add("tessera.configuration.ownScreen", "Perfiles y más");
        add("tessera.configuration.ownScreen.tooltip", "Perfiles, carpeta de caché, problemas y créditos.");
        add("tessera.configuration.section", "Sección");
        add("tessera.configuration.open", "Abrir...");
        add("tessera.configuration.group.general", "General");
        add("tessera.configuration.group.atlases", "Atlas");
        add("tessera.configuration.group.otherTextures", "Entidades y otras texturas");
        add("tessera.configuration.group.playback", "Cómo se reproducen");
        add("tessera.configuration.group.frames", "Fotogramas");
        add("tessera.configuration.group.mipmapFilter", "Creación de los mipmaps");
        add("tessera.configuration.group.mipmappedTextures", "Texturas que los tienen");
        add("tessera.configuration.group.sampling", "Muestreo");
        add("tessera.configuration.group.inspection", "Inspección");
        add("tessera.configuration.group.relief", "Relieve");
        add("tessera.configuration.group.ground", "Variedad y bordes");
        add("tessera.configuration.group.videoMemory", "Memoria de vídeo");
        add("tessera.configuration.group.systemMemory", "Memoria RAM");
        add("tessera.configuration.group.frameRate", "FPS");
        add("tessera.configuration.group.gpuWork", "Trabajo de la GPU");
        add("tessera.configuration.group.budget", "Presupuesto de VRAM");
        add("tessera.configuration.group.diskCache", "Caché en disco");
        add("tessera.configuration.group.debugScreen", "Pantalla F3");

        addConfigOption("compressionQuality", "Calidad de Compresión",
                "Preajuste de calidad BC7 (0: Más rápido a 8: Máxima fidelidad). Los valores altos solo hacen más lento el primer arranque: el resultado se guarda en la caché de disco. El 8 tarda varias veces más que el valor por defecto a cambio de una mejora pequeña.");
        addConfigOption("disableNativeCompression", "Desactivar Compresión Nativa",
                "Fuerza el comportamiento RGBA vanilla aunque la compresión BC7 esté soportada por la GPU.");

        addConfigOption("compressAnimatedAtlases", "Comprimir Atlas Animados",
                "Comprime también los atlas con texturas animadas, como el de bloques: cada frame se codifica una vez. Desactivado los deja en RGBA8888. Se ignora si Kerria está instalado.");

        addConfigOption("everythingOnGpu", "Todo en la GPU (Muy Experimental)",
                "MUY EXPERIMENTAL. La GPU hace todo el trabajo de Tessera: codifica cada textura donde la ha puesto el juego, comprueba el resultado, y codifica y mezcla los frames de las animadas. La CPU no codifica nada. La caché de disco guarda los atlas para el próximo arranque. No necesita compute shaders, así que debería servir cualquier GPU que mueva el juego. Mientras se cargan las texturas, una GPU floja puede perder fotogramas. Si algo sale mal, se encarga la CPU hasta que se reinicie el juego.");
        addConfigOption("gpuCompression", "Compresión por GPU (Experimental)",
                "EXPERIMENTAL: codifica BC7 en la GPU en vez de en la CPU. Necesita OpenGL 4.3 (no disponible en macOS). Puede verse peor, dar tirones o cerrar el juego con algunos drivers; Tessera la comprueba al arrancar y sigue en la CPU si la comprobación falla. También guarda los frames de las animaciones en la VRAM (hasta 64 MB por atlas, o el doble de la memoria de animaciones si es más) y los copia en la GPU en vez de subirlos en cada tick. F3 muestra cuál se está usando.");

        addConfigOption("compressGuiAtlas", "Comprimir Atlas de la GUI (Experimental)",
                "EXPERIMENTAL: comprime también el atlas de la GUI (iconos, barra rápida, punto de mira), alrededor de 1 MB en vanilla y mucho más con paquetes de recursos grandes. Los píxeles transparentes se escriben para que se decodifiquen exactamente a cero y el punto de mira quede limpio; algunos bordes de iconos pueden perder algo de detalle de color. Solo formatos BC.");

        addConfigOption("highQualityOpaqueAtlases", "Atlas Opacos en Alta Calidad",
                "Guarda los atlas sin transparencia parcial (los cuadros, por ejemplo) en el formato grande: colores más fieles por el doble de su memoria de vídeo, que sigue siendo la cuarta parte de la de vanilla.");

        addConfigOption("arrangeAtlases", "Agrupar Texturas Parecidas",
                "Coloca juntas en el atlas las texturas de colores parecidos. De lejos, hasta dieciséis comparten un bloque comprimido, en el que no caben dieciséis colores sin relación: los ladrillos se veían azules y los tablones, verdes. No cuesta nada.");

        addConfigOption("compressLooseTextures", "Comprimir Entidades (Experimental)",
                "EXPERIMENTAL: comprime también las texturas de las entidades y el panorama del menú principal, a partir de 128x128, unos segundos después de cargarse. Ocupan la cuarta parte de su memoria de vídeo: 18 MB menos en vanilla y cientos con un paquete de alta resolución. No toca las texturas que escribe un mod ni las que no quedarían igual.");

        // Opciones de Memoria
        addConfigOption("releaseSpriteMipmaps", "Liberar Mipmaps de Sprites",
                "Libera los niveles de mipmap que el juego guarda en la RAM de cada sprite después de subir su atlas: 2,5 MB en vanilla y 23 MB con un paquete de bloques de 128x. Los sprites animados conservan los suyos, salvo que los reproduzca el shader.");
        addConfigOption("releaseSpriteImages", "Liberar Imágenes de Sprites",
                "Libera también las imágenes a tamaño completo, salvo las de los objetos: 9 MB más en vanilla y 70 MB con un paquete de 128x. Algunos mods las leen después de la carga y fallan o cierran el juego sin ellas. Pruébalo con los tuyos.");
        addConfigOption("deduplicateSprites", "Deduplicar texturas",
                "Comparte espacio para texturas fijas iguales.");
        addConfigOption("pagedAtlas", "Atlas por páginas (Experimental)",
                "MUY EXPERIMENTAL: para packs cuyas texturas de bloques no caben en la textura más grande que admite la GPU. En vez de reducirlas, las mantiene a tamaño completo en las capas de un array comprimido. No es compatible con el filtrado de texturas, las animaciones por shader, el mip streaming, los mipmaps de entidades ni los efectos de superficie. Un mod que lea el atlas de bloques por su cuenta no encontrará las texturas.");
        addConfigOption("trimAtlases", "Recortar Atlas (Experimental)",
                "EXPERIMENTAL: recorta la parte vacía de los atlas. El juego solo duplica su tamaño, así que hasta la mitad puede estar vacía: con un paquete de 128x esto ahorra la mitad de la memoria de vídeo del atlas de bloques. Puede que un mod o un shader no espere un atlas cuyo tamaño no es potencia de dos.");

        // Opciones de Animaciones
        addConfigOption("splitAnimations", "Separar Animaciones (Experimental)",
                "EXPERIMENTAL: divide en dos el atlas de bloques. Lo que no se mueve se comprime por su cuenta y no se vuelve a tocar. Lo que se mueve va en una textura pequeña aparte, sin comprimir, solo con el frame que se ve en ese momento. Ningún frame se codifica ni se guarda en ningún sitio: es lo que menos memoria de vídeo gasta, el primer arranque más rápido, y no hace esperar a los drivers lentos, como los de las gráficas integradas de Intel. Se desactiva mientras uses un paquete de shaders. Un mod que dibuje bloques con sus propios shaders los mostrará sin movimiento. Reinicia el juego después de cambiarlo.");
        addConfigOption("animationsInShader", "Animaciones en el Shader (Muy Experimental)",
                "MUY EXPERIMENTAL: los shaders que dibujan los bloques reproducen sus animaciones, como hacen Godot, Unreal y Unity con los flipbooks. Todos los frames esperan en la memoria de vídeo, comprimidos, y en cada tick solo se indica cuál mostrar: no se sube ni se copia nada. Se desactiva mientras uses un paquete de shaders. Un mod que dibuje bloques con sus propios shaders los mostrará sin movimiento. Reinicia el juego después de cambiarlo.");
        addConfigOption("animationMemoryMb", "Memoria de Animaciones",
                "Memoria que pueden ocupar los pasos de mezcla de las texturas animadas de un atlas. Las texturas vanilla conservan todos los pasos con cualquier valor. Los paquetes de alta resolución se mezclan en menos pasos para no pasarse: uno de 128x necesita unos 100 para conservarlos todos. Un valor mayor gasta esa RAM de más y alarga el primer arranque.");
        addConfigOption("animationFramesInVram", "Frames de Animación en VRAM",
                "Guarda los frames de las animaciones en la memoria de vídeo y los copia en la GPU en vez de subirlos en cada tick. Sin OpenGL 4.3, como en macOS, se suben a través de un búfer. Ocupa hasta 64 MB de VRAM por atlas, o el doble de la memoria de animaciones si es más. Que sea más rápido depende del driver. En las gráficas integradas de Intel los bloques solo se comprimen con esto, con Separar Animaciones, o si los shaders reproducen las animaciones.");

        // Opciones de Mipmaps y Filtrado
        addConfigOption("mipmapFilter", "Filtro de Mipmaps",
                "Cómo se crean las versiones pequeñas de una textura, las que se dibujan de lejos. No cuesta nada mientras juegas.");
        add("tessera.configuration.mipmapFilter.game", "El de Minecraft");
        add("tessera.configuration.mipmapFilter.game.tooltip", "El de Minecraft: como lo hace esta versión del juego.");
        add("tessera.configuration.mipmapFilter.box", "Caja");
        add("tessera.configuration.mipmapFilter.box.tooltip", "Caja: la media de cada 2x2 píxeles, pero en luz lineal y sin los invisibles, así los colores conservan su brillo.");
        add("tessera.configuration.mipmapFilter.mitchell", "Mitchell");
        add("tessera.configuration.mipmapFilter.mitchell.tooltip", "Mitchell: suave y tranquilo, casi sin halos.");
        add("tessera.configuration.mipmapFilter.kaiser", "Kaiser");
        add("tessera.configuration.mipmapFilter.kaiser.tooltip", "Kaiser: conserva más detalle. Es el nítido que ofrecen los motores de juegos.");
        add("tessera.configuration.mipmapFilter.lanczos", "Lanczos");
        add("tessera.configuration.mipmapFilter.lanczos.tooltip", "Lanczos: el más nítido, con halos leves.");
        addConfigOption("mipmapSharpness", "Nitidez de Mipmaps",
                "Realza las versiones pequeñas de las texturas. En exceso, parpadean de lejos.");
        addConfigOption("preserveCutoutCoverage", "Conservar Densidad del Follaje",
                "De las hojas, la hierba y otras texturas recortadas se dibuja de lejos tanto como de cerca: ni se vacían ni se rellenan con la distancia.");
        addConfigOption("maxTextureResolution", "Tamaño Máximo de Textura",
                "Reduce a la mitad, las veces que haga falta, las texturas de bloques y objetos mayores que esto al cargarlas. Un paquete de 512x a 128 ocupa una dieciseisava parte de su memoria, en la GPU y fuera de ella, y carga mucho antes.");
        addConfigOption("textureFiltering", "Filtrado de Texturas (Experimental)",
                "EXPERIMENTAL: cómo leen los bloques sus texturas. No se cuela nada de la textura de al lado. Mejor con un filtro de mipmaps que no sea el de Minecraft. Se desactiva mientras uses un paquete de shaders.");
        add("tessera.configuration.textureFiltering.game", "El de Minecraft");
        add("tessera.configuration.textureFiltering.game.tooltip", "El de Minecraft: el píxel más cercano. Desde la 1.21.11, el juego tiene una opción propia.");
        add("tessera.configuration.textureFiltering.smooth", "Píxeles Suaves");
        add("tessera.configuration.textureFiltering.smooth.tooltip", "Píxeles Suaves: tan nítido como el de Minecraft, sin dientes de sierra ni bordes que tiemblan entre píxeles. No cuesta casi nada.");
        add("tessera.configuration.textureFiltering.rgss", "RGSS");
        add("tessera.configuration.textureFiltering.rgss.tooltip", "RGSS: cuatro muestras por píxel, para el mínimo parpadeo.");
        add("tessera.configuration.textureFiltering.bilinear", "Bilineal");
        add("tessera.configuration.textureFiltering.bilinear.tooltip", "Bilineal: píxeles difuminados, como en la mayoría de juegos 3D. Para paquetes de alta resolución.");
        add("tessera.configuration.textureFiltering.bicubic", "Bicúbico");
        add("tessera.configuration.textureFiltering.bicubic.tooltip", "Bicúbico: como el bilineal, más redondeado y nítido. El más lento de cerca.");
        addConfigOption("anisotropicFiltering", "Filtrado Anisotrópico (Experimental)",
                "EXPERIMENTAL: mantiene nítidos los suelos y paredes que se alejan de ti. Solo cuesta más lo que se ve en ángulo, hasta este número de muestras por píxel. Se desactiva mientras uses un paquete de shaders.");
        addConfigOption("mipmapBias", "Sesgo de Mipmaps (Experimental)",
                "EXPERIMENTAL: décimas de nivel de mipmap. Por debajo de 0, las texturas son más nítidas de lejos y parpadean más; por encima, lo contrario. Se desactiva mientras uses un paquete de shaders.");
        addConfigOption("smoothAnimations", "Animaciones Suaves (Experimental)",
                "EXPERIMENTAL: con Separar Animaciones o Animaciones en el Shader, mezcla los frames de todas las animaciones, no solo de las que lo piden: el agua y la lava fluyen en vez de ir a saltos. Cuesta una muestra más por píxel animado y nada de memoria.");

        addConfigOption("evenTextureSizes", "Conservar Mipmaps con Texturas Irregulares",
                "El juego no da a un atlas más mipmaps de los que permite su peor textura: una sola de 17x17, de cualquier mod, deja sin ellos a todos los bloques, y todo lo lejano parpadea. Esto amplía esas texturas por un factor entero, así que se ven igual.");
        addConfigOption("fitToBudget", "Ajustar Texturas al Límite",
                "Reduce las texturas más grandes de bloques y objetos hasta que su atlas quepa en el límite de VRAM, como hacen los motores de juegos. Un atlas demasiado grande para la GPU, que cerraría el juego, se ajusta siempre.");
        addConfigOption("asyncUpload", "Subir en Segundo Plano",
                "Los atlas comprimidos llegan a la GPU por un búfer que escribe un hilo en segundo plano, en vez de que el juego espere mientras se copia uno entero. Ocupa el tamaño del atlas en memoria una vez más durante unos frames.");
        addConfigOption("surfaceRelief", "Relieve de Texturas (Experimental)",
                "EXPERIMENTAL: da profundidad a las texturas de los bloques: lo oscuro queda más hondo que lo claro, hasta tantos treintaidosavos de bloque, píxel a píxel de la textura y también en el contorno del bloque. Con 0 son planas. PUEDE SER MUY INEXACTO: la profundidad se adivina por lo claro que es cada píxel, así que una mancha oscura se hunde y una clara sobresale, sea así o no. Un paquete de recursos puede indicar cómo tomar cada textura. De cerca gasta algo de tarjeta gráfica.");
        addConfigOption("reliefOutlines", "Contorno del Relieve (Experimental)",
                "EXPERIMENTAL: el relieve también da forma al contorno del bloque, donde sus bordes y esquinas se ven contra el cielo o lo que haya detrás. Desactivado, quedan rectos y planos, y la tarjeta gráfica trabaja menos.");
        addConfigOption("variedTextures", "Texturas Variadas (Experimental)",
                "EXPERIMENTAL: hace que la grava, la roca, la piedra, la tierra, la arena y otras que se repiten sean algo distintas en cada bloque. No gira nada: hay parches que enseñan la textura desplazada, recortados por donde menos se nota la unión, y las que el propio juego gira, con un corte en cada borde, también encajan. SI CON UN PAQUETE DE RECURSOS SE VEN CORTES O UNIONES RARAS, DESACTÍVALO.");
        addConfigOption("groundTransitions", "Transiciones del Suelo (Experimental)",
                "EXPERIMENTAL: la hierba, la tierra, la arena, la piedra y otros suelos se meten unos en otros por el borde del bloque, en vez de cortarse en línea recta. Hasta 54 bloques de distancia.");
        addConfigOption("fasterFrames", "Fotogramas Más Rápidos",
                "Reduce el trabajo en cada fotograma al preparar las texturas de los shaders y dibujar el texto y la pantalla de depuración. Todo se ve igual.");
        addConfigOption("fasterWorld", "Dibujar el Mundo Más Rápido",
                "Dibuja el mundo con menos trabajo para el procesador, que es lo que limita los FPS cuando no lo hace la tarjeta gráfica: sus secciones comparten lo que el juego prepara otra vez para cada una, y las que no tienen nada se saltan. El mundo se ve igual. Con un mod que dibuja el mundo por su cuenta, como Sodium, no tiene nada que hacer.");
        addConfigOption("fasterEntities", "Dibujar las Entidades Más Rápido",
                "Dibuja mobs, cofres, carteles, objetos en el suelo y partículas con menos trabajo para el procesador: con una sola orden de dibujo para todos los que tienen la misma textura en vez de varias para cada uno, y con sus vértices escritos de una vez. Se ven igual.");
        addConfigOption("textureView", "Vista de Texturas (Experimental)",
                "EXPERIMENTAL: qué hacen los shaders con las texturas de los bloques, como los modos de vista de los motores de juegos.");
        add("tessera.configuration.textureView.off", "Desactivada");
        add("tessera.configuration.textureView.off.tooltip", "Desactivada: los bloques se ven como deben.");
        add("tessera.configuration.textureView.mipmaps", "Mipmaps");
        add("tessera.configuration.textureView.mipmaps.tooltip", "Mipmaps: colorea cada píxel según el nivel de mipmap del que sale. Tal cual para la textura completa, y después verde, amarillo, naranja y rojo.");
        add("tessera.configuration.textureView.samples", "Muestras");
        add("tessera.configuration.textureView.samples.tooltip", "Muestras: colorea cada píxel según las muestras que toma el filtrado anisotrópico, de azul para 2 a rojo para 16.");

        addConfigOption("entityMipmaps", "Mipmaps para Criaturas (Experimental)",
                "EXPERIMENTAL: da mipmaps a las texturas de criaturas, armaduras y demás entidades, que el juego no les da, y las filtra según Filtrado de Texturas y Filtrado Anisotrópico. Dejan de parpadear de lejos. Desactivado mientras se usa un paquete de shaders.");
        addConfigOption("mipStreaming", "Streaming de Mipmaps (Experimental)",
                "EXPERIMENTAL: guarda en la memoria de vídeo todo el detalle de las texturas de los bloques solo mientras están cerca, como hacen los motores de juegos, y lo lee de un archivo al acercarte. Para packs de 256x o más; los menores se dejan como están. Las texturas animadas tienen menos detalle. Necesita mipmaps. Desactivado mientras se usa un paquete de shaders.");
        addConfigOption("streamingPoolMb", "Memoria para Streaming",
                "Memoria de vídeo para el detalle de lo que está cerca. Si no cabe el de todo lo que te rodea, parte se queda borroso.");
        add("tessera.configuration.textureView.streaming", "Streaming");
        add("tessera.configuration.textureView.streaming.tooltip", "Streaming: donde un píxel necesita más detalle del que tiene el atlas, verde si el Streaming de Mipmaps lo tiene y rojo hasta que llega.");
        add("tessera.configuration.note.notOnGpu", "Con Todo en la GPU necesita la biblioteca nativa de Tessera, que no está.");
        add("tessera.configuration.note.needsRelief", "El Relieve de Texturas está desactivado.");
        add("tessera.configuration.note.needsStreaming", "El Streaming de Mipmaps está desactivado.");

        // Opciones de Límite de VRAM
        addConfigOption("vramBudgetTargetMb", "Límite de VRAM",
                "VRAM que puede usar Tessera para los atlas comprimidos y el banco de frames de animación. El banco de frames solo crece dentro de él; un atlas que lo supere se comprime igualmente (sin comprimir ocuparía más), con un aviso en el registro. Se ignora con el Límite Automático activado si la GPU informa de su VRAM.");
        addConfigOption("vramBudgetAuto", "Límite Automático",
                "Calcula el límite a partir de la GPU: tres cuartas partes de su VRAM dedicada (NVIDIA) o de la VRAM libre al arrancar (AMD). Si el driver no la indica, se usa el valor de Límite de VRAM.");

        // Opciones de Caché
        addConfigOption("cacheDirectory", "Directorio de Caché",
                "Nombre de la carpeta donde se almacenan en disco los bloques comprimidos en BC7.");

        // Opciones de Depuración
        addConfigOption("showExtendedDebugBreakdown", "Mostrar Desglose Avanzado de Atlas",
                "Muestra el desglose detallado per-atlas en la pantalla de depuración F3.");

        // Teclas y mensajes Debug
        // Botones de la pantalla de ajustes 
        add("tessera.configuration.undo", "Deshacer cambios");
        add("tessera.configuration.reset", "Restablecer valor por defecto");
        add("tessera.configuration.undoAll", "Deshacer cambios");
        add("tessera.configuration.resetAll", "Restablecer valores");

        // Pantalla de ajustes: estado, perfiles y por qué se bloquea una opción
        add("tessera.configuration.saved", "Las texturas ocupan %s MB en vez de %s MB (%s%% menos)");
        add("tessera.configuration.savedNothing", "Ahora mismo no hay texturas comprimidas");
        add("tessera.configuration.reloads", "Las texturas se recargan al pulsar Hecho");
        add("tessera.configuration.needsRestart", "Reinicia el juego para aplicar todos los cambios");
        add("tessera.configuration.preset", "Perfil");
        add("tessera.configuration.preset.default", "Equilibrado");
        add("tessera.configuration.preset.default.tooltip", "Los valores por defecto: estables y con el mejor equilibrio. Haz clic para pasar al siguiente perfil. Nada cambia hasta que pulses Hecho.");
        add("tessera.configuration.preset.quality", "Mejor Aspecto");
        add("tessera.configuration.preset.quality.tooltip", "La codificación más lenta y fiel, formatos más grandes para cuadros y similares, animaciones más suaves en paquetes de alta resolución, mipmaps más nítidos y texturas filtradas. El primer arranque con unas texturas tarda más, y algunos atlas ocupan el doble de memoria de vídeo.");
        add("tessera.configuration.preset.gpu", "Todo GPU (Muy Experimental)");
        add("tessera.configuration.preset.gpu.tooltip", "La GPU lo codifica todo, también las entidades, y los shaders reproducen las animaciones: el mínimo trabajo posible para la CPU. Hay que reiniciar el juego.");
        add("tessera.configuration.preset.memory", "Mínima Memoria (Experimental)");
        add("tessera.configuration.preset.memory.tooltip", "Comprime también las texturas de entidades y la GUI, y recorta los atlas. Guarda el detalle de los packs de alta resolución solo para lo que está cerca. Puede que otro mod no lo espere. Deja fuera Liberar Imágenes de Sprites, que es más fácil que moleste a alguno.");
        add("tessera.configuration.preset.custom", "Personalizado");
        add("tessera.configuration.preset.custom.tooltip", "Tu propia mezcla. Haz clic para ir a Equilibrado.");
        add("tessera.configuration.compression.on", "Compresión");
        add("tessera.configuration.compression.on.tooltip", "Comprime las texturas para que ocupen la cuarta parte de su memoria de vídeo o menos. Desactivada, todo queda como lo tiene el juego.");
        add("tessera.configuration.openCache", "Abrir Carpeta");
        add("tessera.configuration.openCache.tooltip", "Muestra la carpeta de la caché en tu gestor de archivos.");
        add("tessera.configuration.clearCache", "Vaciar Caché (%s MB)");
        add("tessera.configuration.clearCache.tooltip", "Borra las texturas comprimidas guardadas en disco. Se vuelven a crear la próxima vez que se carguen, y esa carga tarda más. Se aplica al momento.");
        add("tessera.configuration.locked.worldMod", "%s ya dibuja el mundo a su manera, aún más rápido.");
        add("tessera.configuration.locked.shaderMod", "%s dibuja los bloques con shaders que Tessera no puede cambiar.");
        add("tessera.configuration.note.needsNativeOrGpu", "Necesita la biblioteca nativa de Tessera, que no está, o Todo en la GPU.");
        add("tessera.configuration.locked.otherMod", "%s ya se encarga de las texturas animadas: estas opciones están desactivadas y bloqueadas.");
        add("tessera.configuration.version.incompatible", "Incompatible con Minecraft %s");
        add("tessera.configuration.version.compatible", "Compatibles: %s");
        add("tessera.configuration.version.excluded", "Excluidas: %s");
        add("tessera.configuration.about", "Enlaces y créditos");
        add("tessera.configuration.about.tooltip", "Las páginas de Tessera, y de quién es el software que lleva dentro.");
        add("tessera.configuration.about.source", "Código fuente");
        add("tessera.configuration.about.issues", "Avisar de un fallo");
        add("tessera.configuration.about.wiki", "Wiki");
        add("tessera.configuration.about.changelog", "Novedades");
        add("tessera.configuration.about.modrinth", "Modrinth");
        add("tessera.configuration.about.curseforge", "CurseForge");
        add("tessera.configuration.about.read", "Leer %s aquí");
        add("tessera.configuration.about.website", "Página web");
        add("tessera.configuration.about.author", "Autor: %s");
        add("tessera.configuration.about.contributors", "Colaboradores: %s");
        add("tessera.configuration.about.credits", "Hecho con el trabajo de:");
        add("tessera.configuration.about.license", "Licencia de Tessera");
        add("tessera.configuration.about.license.tooltip", "Lo que puedes hacer con Tessera.");
        add("tessera.configuration.problems", "%s partes han fallado y están apagadas: cómo arreglarlo");
        add("tessera.configuration.problems.tooltip", "Qué ha fallado y qué puedes hacer.");
        add("tessera.configuration.problems.title", "Partes que han fallado");
        add("tessera.configuration.problems.how", "Tessera las ha apagado para que el juego siga sin ellas. Hay dos formas de arreglarlo:\n1. Reintentar enciende una. Si vuelve a fallar, se apaga otra vez.\n2. Avisar copia los detalles y abre la página de fallos: pégalos allí.");
        add("tessera.configuration.problems.none", "Todo vuelve a funcionar.");
        add("tessera.configuration.problems.retry", "Reintentar");
        add("tessera.configuration.problems.retry.tooltip", "La enciende y vuelve a cargar las texturas.");
        add("tessera.configuration.problems.report", "Avisar");
        add("tessera.configuration.problems.report.tooltip", "Copia los detalles y abre un aviso nuevo de GitHub en tu navegador. Pégalos allí con Ctrl+V. No se envía nada hasta que lo envíes tú.");
        add("tessera.configuration.problems.logs", "Abrir registros");
        add("tessera.configuration.problems.logs.tooltip", "Muestra la carpeta de latest.log, que ayuda a saber qué ha pasado.");
        add("tessera.configuration.problems.crash", "Cerró el juego la última vez");
        add("tessera.configuration.problems.crashed", "El juego se cerró por su culpa la última vez (%s)");
        add("tessera.configuration.failed", "Apagado porque ha fallado: %s");
        add("tessera.configuration.failed.fix", "\"Partes que han fallado\", en la primera pantalla, dice cómo arreglarlo.");
        add("tessera.configuration.module.compression", "Compresión");
        add("tessera.configuration.module.animations", "Texturas animadas");
        add("tessera.configuration.module.gpu", "Trabajo en la GPU");
        add("tessera.configuration.module.layout", "Orden de los atlas");
        add("tessera.configuration.module.pages", "Atlas por páginas");
        add("tessera.configuration.module.sizes", "Tamaños de textura");
        add("tessera.configuration.module.mipmaps", "Mipmaps");
        add("tessera.configuration.module.shaders", "Shaders y filtrado");
        add("tessera.configuration.module.streaming", "Streaming de mipmaps");
        add("tessera.configuration.module.entities", "Mipmaps de entidades");
        add("tessera.configuration.module.loose_textures", "Texturas de entidades");
        add("tessera.configuration.module.memory", "Liberar memoria");
        add("tessera.configuration.module.cache", "Caché en disco");
        add("tessera.configuration.module.vram", "Presupuesto de VRAM");
        add("tessera.configuration.module.frames", "Dibujo de cada fotograma");
        add("tessera.configuration.module.world", "Dibujo del mundo");
        add("tessera.configuration.module.faster_entities", "Dibujo de las entidades");
        add("tessera.configuration.module.debug", "Información de depuración");
        add("tessera.configuration.note.needsCompression", "Necesita la Compresión activada.");
        add("tessera.configuration.note.notWithShader", "No se usa mientras el shader reproduce las animaciones.");
        add("tessera.configuration.note.needsAnimated", "Necesita que se compriman los atlas animados.");
        add("tessera.configuration.note.notPossibleHere", "No es posible en este sistema o en esta versión de Minecraft.");
        add("tessera.configuration.note.includedInGpu", "Todo en la GPU ya incluye esto.");
        add("tessera.configuration.note.onWithGpu", "Siempre activado mientras codifica la GPU.");
        add("tessera.configuration.note.includedInImages", "Incluido en Liberar Imágenes de Sprites.");
        add("tessera.configuration.note.needsShaderAnimations", "Necesita Separar Animaciones o las Animaciones en el Shader.");
        add("tessera.configuration.note.notWhilePaged", "No mientras el atlas de bloques va por páginas.");
        add("tessera.configuration.note.notWithPages", "No es compatible con los efectos de shader o el mip streaming activados.");
        add("tessera.configuration.note.notWithSplit", "Ya las reproduce Separar Animaciones.");
        add("tessera.configuration.note.needsMipmapFilter", "Necesita un filtro de mipmaps que no sea el de Minecraft.");
        add("tessera.configuration.note.notWithShaderPack", "Hay un paquete de shaders en uso: lee las texturas a su manera.");
        add("tessera.configuration.note.noLimit", "(sin límite)");
        add("tessera.configuration.note.off", "(desactivado)");
        add("tessera.configuration.note.quality.fastest", "(el más rápido)");
        add("tessera.configuration.note.quality.default", "(por defecto)");
        add("tessera.configuration.note.quality.best", "(el mejor)");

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
