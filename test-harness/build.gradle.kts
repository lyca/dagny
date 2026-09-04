plugins {
    id("buildlogic.java-library-conventions")
}

dependencies {
    implementation(project(":runtime"))
    implementation(project(":compiler"))
}
