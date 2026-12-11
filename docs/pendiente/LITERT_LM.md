# LiteRT-LM (NPU) — pendiente de aprobación

`LiteRtLmInference.kt.txt` es el motor para modelos `.litertlm` (NPU → GPU → CPU, con BackendGuard).
No está en la app porque `com.google.ai.edge.litertlm:litertlm-android` 0.20.1 está compilado con
Kotlin 2.4 y el proyecto usa Kotlin 2.1.0: el compilador lo rechaza ("binary version of its metadata
is 2.4.0, expected version is 2.1.0"). Subir Kotlin pide aprobación (REGLAS_AGENTES, regla 11).

Para activarlo:
1. Subir Kotlin a 2.4 (con aprobación) o fijar una versión de litertlm-android compilada con Kotlin ≤ 2.2.
2. Copiar el archivo a `app/src/main/kotlin/io/trazo/app/ai/LiteRtLmInference.kt`, agregar la dependencia
   y el caso `"litertlm"` en `LocalCompletion`, `LocalModelStore` (encabezado `LITERTLM`) y las descargas.
3. Para el NPU además hacen falta las bibliotecas del fabricante (Qualcomm QAIRT/QNN o MediaTek
   NeuroPilot, con licencia) y modelos compilados para cada chip.
