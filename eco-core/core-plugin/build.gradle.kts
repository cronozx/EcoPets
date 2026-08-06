group = "com.willfp"
version = rootProject.version

dependencies {
    compileOnly("io.papermc.paper:paper-api:1.21.8-R0.1-SNAPSHOT")
    compileOnly("com.github.ben-manes.caffeine:caffeine:3.0.2")
    // 2026.x EcoSkills artifacts are shaded with eco's relocated Kotlin, so kotlinc cannot read
    // their @Metadata and every top-level/extension function is invisible. 4.9.0 is the last
    // release with plain metadata; the JVM signatures we use are byte-identical in both.
    compileOnly("com.willfp:EcoSkills:4.9.0")

    implementation("com.willfp:ecomponent:1.5.0")
    implementation("com.willfp:ModelEngineBridge:1.4.0")
}

tasks {
    build {
        dependsOn(publishToMavenLocal)
    }
}

publishing {
    publications {
        create<MavenPublication>("shadow") {
            from(components["java"])
            artifactId = rootProject.name
        }
    }

    publishing {
        repositories {
            maven {
                name = "Auxilor"
                url = uri("https://repo.auxilor.io/repository/maven-releases/")
                credentials {
                    username = System.getenv("MAVEN_USERNAME")
                    password = System.getenv("MAVEN_PASSWORD")
                }
            }
        }
    }
}