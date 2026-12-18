# Development Notes

## Build

Use JDK 25. The default build uses the published Flashback jar pinned by Modrinth version ID in `gradle.properties`, since release numbers may be shared across Minecraft versions.

```powershell
.\gradlew.bat build
```

To build against a matching local `../Flashback` checkout instead, build Flashback first and pass `-Pflashback.useLocalJar=true`.

Build output:
- `build/libs/`
