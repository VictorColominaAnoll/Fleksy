# Plan de acción: teclado Android estilo Fleksy (uso personal)

## Objetivo

Un teclado (IME) para Android que se comporte como Fleksy:

- Teclas grandes y una autocorrección muy tolerante: puedes pulsar "más o menos" cerca de la letra y acierta la palabra.
- Se escribe sobre todo con gestos (deslizar para espacio, para borrar o para cambiar de sugerencia).
- Diseño minimalista, con tamaños de teclado y un modo "invisible".
- Funciona sin conexión y no envía datos a ningún sitio.

> Nota: es un clon funcional para uso propio. No hay que copiar el logo, los iconos ni otros recursos gráficos de Fleksy, y la app necesita su propio nombre (p. ej. *Flex*, *Fluxo*…). "Fleksy" es una marca registrada.

---

## Decisiones técnicas

| Tema | Decisión | Motivo |
|---|---|---|
| Lenguaje | **Kotlin** | Es el estándar actual en Android |
| Base del IME | `InputMethodService` nativo | Es la API oficial para teclados |
| Dibujo del teclado | **`View` propia con Canvas** (no Compose para las teclas) | Menor latencia y control total de táctil y gestos |
| Pantalla de ajustes | Jetpack Compose | Rápido de hacer; aquí el rendimiento no importa |
| Motor de predicción | Propio en Kotlin: modelo espacial + modelo de lenguaje (n-gramas) | Es el "corazón" de Fleksy y conviene entenderlo y ajustarlo |
| Almacenamiento | Diccionario en un fichero binario (trie) en `assets/` + **Room** para lo aprendido | Rápido de cargar y fácil de actualizar |
| minSdk / targetSdk | 26 / la última disponible | Cubre casi cualquier móvil actual |
| Distribución | APK firmado instalado a mano (ADB o archivo) | No hace falta Play Store |
| Permisos | **Ninguno de red** (sin `INTERNET`) | Privacidad garantizada por diseño |

**Referencias open source para consultar (no hace falta copiarlas):**

- **HeliBoard**, derivado de AOSP LatinIME: cómo resuelve la autocorrección y los diccionarios.
- **FlorisBoard**: arquitectura moderna en Kotlin.
- Los diccionarios `.dict` de AOSP y las listas de frecuencia de palabras de OpenSubtitles o Wikipedia, para español e inglés.

> Alternativa más rápida: hacer un *fork* de HeliBoard y cambiarle los gestos y el diseño. Se tendría algo usable antes, pero el código es grande y difícil de moldear. **Recomendación: empezar desde cero** y consultar esos proyectos como referencia.

---

## Fases

### Fase 0: Preparación (½ día)
- [ ] Instalar Android Studio y el SDK, y activar la depuración USB en el móvil.
- [ ] Crear el proyecto `app/` (Kotlin, Gradle KTS) con los módulos:
  - `app`: el servicio IME y los ajustes.
  - `engine`: el motor de predicción, en Kotlin puro y testeable en la JVM.
- [ ] Configurar CI básica (GitHub Actions: compilar y ejecutar los tests).

### Fase 1: Teclado mínimo funcional (MVP) (2–4 días)
- [ ] `KeyboardService : InputMethodService` + `res/xml/method.xml` + su declaración en `AndroidManifest.xml`.
- [ ] Una actividad de bienvenida que guíe para **activar** el teclado y **seleccionarlo** como predeterminado.
- [ ] Layouts definidos en JSON/XML: QWERTY español (con `ñ`), símbolos y números.
- [ ] La `View` del teclado dibuja las teclas, detecta pulsaciones y envía texto con `currentInputConnection.commitText()`.
- [ ] Teclas especiales: mayúsculas (simple, doble = bloqueo), borrar (con repetición al mantener), intro (respeta `imeOptions`: buscar, enviar, siguiente…) y cambio a símbolos.
- [ ] Vibración y sonido opcionales al pulsar.
- [ ] Adaptarse al tipo de campo: email, URL, número, contraseña (sin aprender ni sugerir).

✅ *Hito: se puede escribir en cualquier app, aunque todavía sin autocorrección.*

### Fase 2: Gestos tipo Fleksy (2–3 días)
Un detector de gestos propio que distinga **tap** de **swipe** (por distancia, velocidad y dirección) en cualquier parte del teclado:

| Gesto | Acción |
|---|---|
| Swipe → derecha | Espacio (y aceptar la palabra corregida) |
| Swipe → derecha dos veces | Punto + espacio (`. `) |
| Swipe ← izquierda | Borrar la palabra entera |
| Swipe ← izquierda y mantener | Seguir borrando palabras |
| Swipe ↓ abajo | Siguiente sugerencia (sustituye la palabra) |
| Swipe ↑ arriba | Sugerencia anterior; si estás al principio, deshacer la corrección y volver a lo tecleado |
| Swipe derecha tras puntuación | Ir pasando por distintos signos (`. , ? !`) |
| Mantener tecla | Acentos y caracteres alternativos (á, é, ü, ¿, ¡…) |

- [ ] Ajustes de sensibilidad del swipe (distancia mínima).
- [ ] Animación o resaltado breve para confirmar cada gesto.

> Revisa esta tabla con tu memoria de Fleksy y ajústala: es lo que más define la sensación de uso.

### Fase 3: Motor de autocorrección (1–2 semanas, la parte más importante)
Es lo que hacía especial a Fleksy. El enfoque es un **decodificador probabilístico**:

1. **Modelo espacial:** cada pulsación es un punto (x, y). Para cada tecla se calcula la probabilidad de que fuera la intención del usuario, con una gaussiana centrada en la tecla. Así una pulsación entre la `e` y la `r` cuenta para las dos.
2. **Modelo de lenguaje:**
   - Unigramas: la frecuencia de cada palabra, a partir de un diccionario de unas 100–200k palabras por idioma.
   - Bigramas: la probabilidad de cada palabra según la anterior, para el contexto ("de la", "por favor").
3. **Búsqueda:** se recorre un **trie** del diccionario con *beam search*. La puntuación combina el modelo espacial (pulsaciones frente a letras de la palabra) con el modelo de lenguaje, y admite inserciones, omisiones y transposiciones con penalización.
4. **Salida:** las N mejores palabras. La primera se aplica automáticamente con el espacio y el resto se recorren con swipe arriba/abajo.

Tareas:
- [ ] Script (Python o Kotlin) que construya el diccionario binario a partir de listas de frecuencias (ES + EN).
- [ ] `engine`: trie compacto, modelo espacial que usa las coordenadas reales de las teclas del layout, y scoring.
- [ ] Barra de sugerencias (opcional y ocultable, porque Fleksy funciona bien sin ella).
- [ ] Mayúsculas automáticas al inicio de frase, después de `. ? !`.
- [ ] Contracciones y apóstrofes (para el inglés).
- [ ] **Tests unitarios** con casos reales: secuencias de toques imprecisos → palabra esperada.
- [ ] Objetivo de rendimiento: menos de 10 ms por pulsación en un móvil medio.

### Fase 4: Aprendizaje y diccionario personal (3–5 días)
- [ ] Aprender las palabras nuevas que escribes y no corriges, o que restauras con swipe arriba.
- [ ] Subir la frecuencia de las palabras que usas mucho y aprender bigramas propios.
- [ ] Pantalla para ver, añadir y borrar palabras del diccionario personal.
- [ ] Atajos de texto (p. ej. `qtal` → "¿Qué tal?").
- [ ] Exportar e importar el diccionario a un fichero, como copia de seguridad.
- [ ] No aprender nada en campos de contraseña ni en modo incógnito.

### Fase 5: Aspecto y tamaños (3–5 días)
- [ ] Tres tamaños de teclado: grande, mediano y pequeño.
- [ ] **Modo invisible:** sin teclas visibles, solo el área táctil, gracias al modelo espacial.
- [ ] Temas: oscuro, claro y Material You (colores del sistema), con un mínimo de iconos propios.
- [ ] Popup de la tecla al pulsar (activable o no).
- [ ] Modo a una mano o desplazado a un lado.

### Fase 6: Extensiones (opcionales, según qué echas de menos)
- [ ] Fila de números fija encima.
- [ ] Panel de emojis con recientes y búsqueda.
- [ ] Control del cursor deslizando sobre la barra espaciadora o con dos dedos.
- [ ] Historial del portapapeles.
- [ ] Cambio rápido de idioma (ES ⇄ EN), o detección automática por palabra.
- [ ] Atajos (*hotkeys*) a acciones: seleccionar todo, copiar, pegar.

### Fase 7: Pulido y uso diario (continuo)
- [ ] Usarlo como teclado principal y apuntar los fallos de autocorrección en un "log de errores" para ajustar los pesos.
- [ ] Medir la latencia y el consumo de batería con el Profiler de Android Studio.
- [ ] Revisar la compatibilidad con apps problemáticas (WhatsApp, Chrome, campos web, Telegram).
- [ ] Generar un APK release firmado con tu propia keystore y guardarla bien, porque sin ella no podrás actualizar la app.

---

## Estimación total

| Bloque | Tiempo aproximado (a tiempo parcial) |
|---|---|
| Fases 0–2 (teclado usable con gestos) | 1–2 semanas |
| Fase 3 (autocorrección buena) | 2–4 semanas, más ajustes continuos |
| Fases 4–5 | 1–2 semanas |
| Fase 6 | según lo que quieras |

## Riesgos

- **La calidad de la autocorrección** es lo difícil. Se mitiga con tests a partir de casos reales, ajustando los pesos y con buenos diccionarios.
- **Las particularidades de `InputConnection`:** algunas apps se comportan raro al reemplazar texto. Se mitiga probando pronto en las apps que más usas.
- **Las restricciones de Android** sobre los IME (por ejemplo, que el sistema cierre el servicio). Se mitiga manteniendo el servicio ligero y cargando el diccionario de forma perezosa.

## Decisiones tomadas (respuestas)

| Pregunta | Respuesta | Consecuencia |
|---|---|---|
| Idiomas | Español, catalán e inglés | Tres diccionarios y una tecla de idioma (ES/CA/EN). Fila 2 con `ñ` (ES) o `ç` (CA) |
| Lo imprescindible | Borrar deslizando a la izquierda y la distribución de las teclas | El swipe ← borra palabras y repite si mantienes el dedo. El layout está definido como datos (`engine/.../KeyboardLayout.kt`) para clavarlo |
| Cómo escribías | A toques, usando la barra de sugerencias | Sin escritura deslizada (glide). La barra de sugerencias siempre visible |
| Android | 16 | `targetSdk 36`, `minSdk 30` |

## Estado

- [x] Fase 0: proyecto Gradle con dos módulos (`engine` en Kotlin puro, `app` Android) y wrapper.
- [x] Fase 1 (código escrito): servicio IME, layouts ES/CA/EN + símbolos, mayúsculas (doble toque = bloqueo), borrar con repetición, intro según el campo, popup de acentos, vibración y sonido, ajustes y asistente de activación.
- [x] Fase 2 (código escrito): gestos ← → ↑ ↓, punto con doble espacio o doble swipe, escritura con varios dedos a la vez.
- [x] Fase 3 (primera versión): decodificador espacial + frecuencias con tolerancia a una letra de más o de menos y acentos automáticos. ~1 ms por palabra; tests con los diccionarios reales.
- [x] Fase 4 (básico): aprende las palabras que usas y añade palabras nuevas con swipe ↑.
- [ ] Probar en el móvil y ajustar la sensación (umbral de swipe, tamaños, pesos de la corrección).
- [x] Distribución de teclas y aspecto copiados de las capturas de Fleksy:
  - Letras sin fondo sobre franjas claras; ⇧ y ⌫ del mismo ancho que una letra; fila inferior 123 · emoji · espacio · . · ⏎.
  - Dos páginas de símbolos; `•••` y sugerencias en píldoras arriba; burbuja turquesa al pulsar.
  - Idioma deslizando sobre la barra espaciadora (◀ EN · ES · CA ▶).
- [ ] Panel de emojis completo (ahora es una página con 24 emojis frecuentes).
- [ ] Contracciones del inglés (*don't*, *I'm*) y palabras catalanas con `l·l` (*col·legi*), que no están en las listas de frecuencias.
- [ ] Bigramas (contexto de la palabra anterior).
- [ ] Fases 5 y 6.
