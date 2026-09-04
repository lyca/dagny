plugins {
    id("buildlogic.java-library-conventions")
    antlr
}

dependencies {
    antlr(libs.antlr.tool)
    api(project(":runtime"))
    implementation(libs.antlr.runtime)
}

tasks.generateGrammarSource {
    maxHeapSize = "1g"
    arguments = listOf("-visitor", "-no-listener")
}
