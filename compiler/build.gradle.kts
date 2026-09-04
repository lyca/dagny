plugins {
    id("buildlogic.java-library-conventions")
}

dependencies {
    api(project(":runtime"))
    implementation(libs.antlr.runtime)
}
