@echo off
rem Runs on Windows. On macOS and Linux use ./inspect
call "%~dp0mvnw.cmd" -q -f "%~dp0pom.xml" test-compile exec:java "-Dexec.mainClass=com.amigoscode.realdb.check.Inspect" "-Dexec.classpathScope=test" "-Dexec.args=%*"
