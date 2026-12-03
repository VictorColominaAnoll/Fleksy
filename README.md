# Tecla

Teclado para Android inspirado en cómo funcionaba Fleksy: autocorrección muy tolerante y escritura con gestos. Es para uso personal y no está relacionado con Fleksy.

- **Idiomas:** español, catalán e inglés.
- **Gestos:**
  - Deslizar → : espacio (y corrige la palabra).
  - Deslizar → dos veces: punto.
  - Deslizar ← : borra la palabra. Si mantienes el dedo, sigue borrando.
  - Deslizar ↓ / ↑ : cambia entre las sugerencias.
  - Deslizar ↑ sobre lo que escribiste: lo añade al diccionario.
  - Deslizar ↓ / ↑ justo después de un signo: lo cambia (. , ? ! : ;).
  - Deslizar ← / → sobre la barra espaciadora: cambia de idioma.
- **Acentos:** mantén pulsada una tecla (á, à, ç, ñ, l·l…).
- **Privacidad:** no tiene permiso de Internet, así que nada sale del móvil.

El plan completo está en [PLAN.md](PLAN.md).

## Estructura

| Carpeta | Qué hay |
|---|---|
| `engine/` | Motor de corrección en Kotlin puro: layouts, diccionario (trie) y decodificador. Tiene tests. |
| `app/` | La app Android: el servicio del teclado (`KeyboardService`), el dibujo y los gestos (`KeyboardView`), la barra de sugerencias y los ajustes. |
| `app/src/main/assets/dict/` | Diccionarios con frecuencias (es, ca, en). |
| `tools/build_dictionaries.py` | Script que regenera los diccionarios. |

## Compilar e instalar

1. Instala [Android Studio](https://developer.android.com/studio) y abre esta carpeta.
2. Conecta el móvil con la depuración USB activada y pulsa **Run**. También puedes hacerlo desde la terminal:

```bash
./gradlew assembleDebug
```

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

3. Abre la app **Tecla**, pulsa **Activar el teclado en Ajustes** y después **Elegir Tecla como teclado**.

Para pasar los tests del motor:

```bash
./gradlew :engine:test
```

## Créditos

Los diccionarios salen de [FrequencyWords](https://github.com/hermitdave/FrequencyWords) de Hermit Dave (frecuencias de OpenSubtitles 2018), con licencia CC-BY-SA 4.0.
