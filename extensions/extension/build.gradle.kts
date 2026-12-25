extension {
    name = "extensions/extension.mpe"
}

android {
    namespace = "com.theshoqanebi.morphi.extension"
}

// The agent is plain Java and uses only the Android framework, so nothing in it
// can clash with the libraries of the app it is added to.
configurations.configureEach {
    if (name.endsWith("RuntimeClasspath")) {
        exclude(group = "org.jetbrains.kotlin")
        exclude(group = "org.jetbrains", module = "annotations")
    }
}
