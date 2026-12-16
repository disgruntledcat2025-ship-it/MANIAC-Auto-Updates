# MANIAC 1.0.153 — direct internal hook API

Base: MANIAC 1.0.152 (Minecraft 1.20.1 / Forge 47.4.29 / Java 17).

## Why this exists

The previous hook implementations looked up private members on
`com.maniacgamemod.ManiacGameMod` by class, method, and field names at runtime.
The 1.0.153 sources use ordinary typed Java references instead.

The API surface is deliberately package-private: the helpers live in
`com.maniacgamemod`, so they can use only the core members that need to be
shared inside this mod. Unrelated private implementation details remain private.

## Contents

- `RoundIntegrityHooks.java`
- `RoundIntegrityHooksExtra.java` (also removes the same-mod reflection that
  existed in this adjacent helper)
- `ManiacAbilityRecoveryHooks.java`
- `IcicleChargeHooks.java`
- `YetiTrapTestCommand.java`
- `compile-api/ManiacGameMod.java`: compile-time contract only. This stub is
  compiled in a separate source set and is never packaged.
- `ManiacJarPatcher153.java`: changes the exact core member access flags in
  the 1.0.152 class file and merges the compiled helper classes.
- `MANIAC-1.0.153-MAIN-API.md`: exact source-level access changes.

The optional Maniac Lives bridge in `RoundIntegrityHooksExtra` remains
reflective because it targets a separate mod's optional API. Reflection used
for the fallback ItemStack display-name setter also remains external to
`ManiacGameMod`.

The CI build starts from the exact 1.0.152 JAR and verifies the input hash,
core member access, direct helper references, metadata, and archive integrity.
A live Minecraft playtest is separate and is not claimed by the CI build.
