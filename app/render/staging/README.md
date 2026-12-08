# Renderers waiting for the ARCore sample code

`ModelPointRenderer.kt` (N3) and `ScanVolumeRenderer.kt` (N4) draw with the
`samplerender` classes from Google's `hello_ar_java` sample (`SampleRender`,
`Shader`, `Mesh`, `VertexBuffer`). Those classes are not in the repo yet; they
arrive with the starter app (ticket Y1).

They live here, outside any source root, so `main` keeps building. Once
`com.google.ar.core.examples.java.common.samplerender` is in the app:

1. Move both files into `app/render/src/main/kotlin/com/scantoar/render/`.
2. Build, and fix any small API differences against the sample's classes.
3. Their shaders are already in `app/src/main/assets/shaders/`.
