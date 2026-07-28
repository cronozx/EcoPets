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

publishing {
    publications {
        register<MavenPublication>("maven") {
            groupId = project.group.toString()
            version = project.version.toString()
            artifactId = rootProject.name

            artifact(rootProject.tasks.shadowJar.get().archiveFile)
        }
    }

    publishing {
        repositories {
            maven {
                name = "auxilor"
                url = uri("https://repo.auxilor.io/repository/maven-releases/")
                credentials {
                    username = System.getenv("MAVEN_USERNAME")
                    password = System.getenv("MAVEN_PASSWORD")
                }
            }
        }
    }
}

tasks {
    build {
        dependsOn(publishToMavenLocal)
    }
}
