#!/bin/bash
# Sandbox verification for KelasEMan: aapt2 resources + kotlinc compile (no Gradle).
# Full Gradle build happens on GitHub Actions (Java TCP is blocked here).
set -e
cd "$(dirname "$0")"
JDK=~/tools/jdk17
AAPT2=~/android-sdk/build-tools/34.0.0/aapt2
ANDROID_JAR=~/android-sdk/platforms/android-34/android.jar
KOTLINC_LIB=~/tools/kotlinc/kotlinc/lib
DEPS=~/tools/deps
OUT=build-check
rm -rf $OUT && mkdir -p $OUT/compiled $OUT/gen-r $OUT/r-classes $OUT/classes

echo "== aapt2 compile =="
$AAPT2 compile --dir app/src/main/res -o $OUT/compiled.zip
echo "== aapt2 link =="
# Real manifest has no package attr (AGP 8 namespace in build.gradle.kts);
# aapt2 needs one, so link against a temp copy with it injected.
sed 's|<manifest |<manifest package="com.moviebox.app" |' \
  app/src/main/AndroidManifest.xml > $OUT/AndroidManifest-check.xml
$AAPT2 link -o $OUT/app-check.apk --manifest $OUT/AndroidManifest-check.xml \
  -I "$ANDROID_JAR" --java $OUT/gen-r -R $OUT/compiled.zip --auto-add-overlay
echo "== javac R.java =="
find $OUT/gen-r -name "*.java" > $OUT/r-sources.txt
"$JDK/bin/javac" -cp "$ANDROID_JAR" -d $OUT/r-classes @$OUT/r-sources.txt

echo "== kotlinc =="
CP="$OUT/r-classes:$ANDROID_JAR:$DEPS/okhttp-4.12.0.jar:$DEPS/okio-jvm-3.6.0.jar"
for j in "$DEPS"/*-classes.jar "$DEPS"/*.jar ~/tools/deps-player/*.jar ~/tools/deps-player11/*.jar; do
  case "$j" in
    *kotlin-compiler-embeddable*|*kotlin-compose-compiler-plugin*|*r8-*|*room*|*sqlite*|*datastore*|*jadx*|*okhttp*|*okio*|*work-runtime-ktx-android*) continue;;
  esac
  CP="$CP:$j"
done
CP="$CP:$KOTLINC_LIB/kotlin-stdlib.jar:$KOTLINC_LIB/kotlinx-coroutines-core-jvm.jar"
mkdir -p $OUT/stub/com/moviebox/app
cat > $OUT/stub/com/moviebox/app/BuildConfig.java <<'EOF'
package com.moviebox.app;
public final class BuildConfig { public static final String VERSION_NAME="3.0-beta.1"; public static final int VERSION_CODE=20; }
EOF
"$JDK/bin/javac" -d $OUT/r-classes $OUT/stub/com/moviebox/app/BuildConfig.java
find app/src/main/java -name "*.kt" > $OUT/kotlin-sources.txt
"$JDK/bin/java" -cp "$DEPS/kotlin-compiler-embeddable-2.0.20.jar:$KOTLINC_LIB/kotlin-stdlib.jar:$KOTLINC_LIB/kotlinx-coroutines-core-jvm.jar:$KOTLINC_LIB/trove4j.jar:$KOTLINC_LIB/annotations-13.0.jar" \
  org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -Xplugin="$DEPS/kotlin-compose-compiler-plugin-embeddable-2.0.20.jar" \
  -jvm-target 17 -cp "$CP" -d $OUT/classes @$OUT/kotlin-sources.txt
echo "== BUILD CHECK OK =="
