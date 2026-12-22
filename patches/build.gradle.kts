group = "com.theshoqanebi.morphi"

patches {
    about {
        name = "morphi-patches"
        description = "Morphe patches"
        source = "git@github.com:theshoqanebi/morphi-patches.git"
        author = "theshoqanebi"
        contact = "https://github.com/theshoqanebi"
        website = "https://github.com/theshoqanebi/morphi-patches"
        license = "GPLv3"
    }
}

// Separate configuration so gson is available at runtime for the
// generatePatchesList task but never bundled into the APK.
val patchListGeneratorClasspath = configurations.create("patchListGeneratorClasspath")

dependencies {
    compileOnly(libs.gson)
    patchListGeneratorClasspath(libs.gson)
}

tasks {
    register<JavaExec>("generatePatchesList") {
        description = "Build patch with patch list"

        dependsOn(build)

        classpath = sourceSets["main"].runtimeClasspath + patchListGeneratorClasspath
        mainClass.set("util.PatchListGeneratorKt")
    }

    // Used by gradle-semantic-release-plugin.
    publish {
        dependsOn("generatePatchesList")
    }
}
