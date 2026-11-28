pluginManagement { resolutionStrategy { eachPlugin { if (requested.id.id == "com.google.devtools.ksp") useModule("com.google.devtools.ksp:symbol-processing-gradle-plugin:${requested.version}") } }; repositories { google(); maven("https://maven.aliyun.com/repository/central"); maven("https://maven.aliyun.com/repository/gradle-plugin"); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS); repositories { google(); maven("https://maven.aliyun.com/repository/central"); mavenCentral() } }
rootProject.name = "GheziJoon"
include(":app")
