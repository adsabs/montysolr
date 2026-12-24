plugins {
	java
	antlr
	id("org.gradle.test-retry") version "1.5.9"
}

repositories {
	mavenCentral()
}

val solrVersion = "9.11.0"
val luceneVersion = "9.12.3"

dependencies {
	antlr("org.antlr:antlr:3.5.2")

	implementation("org.antlr:antlr-runtime:3.5.2")
	implementation("org.apache.solr:solr-core:$solrVersion")
	implementation("org.apache.lucene:lucene-core:$luceneVersion")
	implementation("org.apache.lucene:lucene-memory:$luceneVersion")
	implementation("org.apache.lucene:lucene-queryparser:$luceneVersion")
	implementation("org.apache.lucene:lucene-join:$luceneVersion")
	implementation("org.apache.lucene:lucene-misc:$luceneVersion")
	implementation("org.apache.lucene:lucene-suggest:$luceneVersion")
	implementation("org.apache.lucene:lucene-highlighter:$luceneVersion")

	// Match the libraries on the standalone Solr server classpath.
	implementation("org.apache.commons:commons-lang3:3.20.0")
	implementation("com.google.guava:guava:33.6.0-jre")
	implementation("org.apache.logging.log4j:log4j-layout-template-json:2.26.1")
	implementation("com.anyascii:anyascii:0.3.2")

	testImplementation("junit:junit:4.13.2")
	testImplementation("org.antlr:stringtemplate:3.2.1")
	testImplementation("org.apache.solr:solr-test-framework:$solrVersion")
	testImplementation("org.apache.solr:solr-scripting:$solrVersion")
	testImplementation("org.apache.lucene:lucene-test-framework:$luceneVersion")
	testImplementation("org.apache.lucene:lucene-backward-codecs:$luceneVersion")
	testImplementation("org.apache.lucene:lucene-codecs:$luceneVersion")
	testImplementation("com.univocity:univocity-parsers:2.9.1")
	testImplementation("commons-io:commons-io:2.16.1")
}

java {
	toolchain {
		languageVersion.set(JavaLanguageVersion.of(21))
	}
}

tasks.withType<Test>().all {
	jvmArgs("-Djava.security.egd=file:/dev/./urandom")

	retry {
		maxRetries.set(3)
		maxFailures.set(10)
		failOnPassedAfterRetry.set(false)
	}
}

