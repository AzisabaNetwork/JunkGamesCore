// Puts the JunkGames menu on the quick actions key (G) and into the pause menu. Written in Java and
// as a Paper plugin: it runs in the bootstrap phase, before JunkGamesCore and its Kotlin are there.
version = "1.0.0"

tasks.jar {
    archiveBaseName.set("JunkGamesQuickMenu")
}

tasks.processResources {
    val props = mapOf("version" to project.version.toString())
    inputs.properties(props)
    filesMatching("paper-plugin.yml") { expand(props) }
}
