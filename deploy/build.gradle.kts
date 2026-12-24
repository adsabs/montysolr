plugins {
	java
}

repositories {
	mavenCentral()

	// Required for Solr restlet dependency
	maven {
		url = uri("https://maven.restlet.talend.com")
	}
}

dependencies {
	implementation(project(":montysolr"))
}

// Copy libs to build/libs so they can be added to solr's lib path later
tasks.register<Copy>("copyDependenciesToLib") {
    into("$buildDir/libs")
    from(project.configurations.runtimeClasspath)
}

// Keep release inputs separate from the deployment staging area, which may contain stale jars.
tasks.register<Sync>("stageStandaloneRelease") {
    into(layout.buildDirectory.dir("standalone-inputs"))
    from(configurations.runtimeClasspath) {
        include("montysolr.jar", "solr-*.jar", "lucene-*.jar", "antlr-runtime-*.jar", "anyascii-*.jar")
    }
}

tasks {
	build {
		dependsOn("copyDependenciesToLib")
	}
}
