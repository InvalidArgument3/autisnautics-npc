# NPC source recovery

The December 17 handoff omitted the Java package `dev.autisnautics.npc.build` from both source trees. The package name overlaps with Gradle's output directory. When exporting, exclude only the project-level `/build/` folder.

The five production files in that package were reconstructed with Vineflower 1.10.1 from the handoff's own NPC 0.1.0 jar (SHA-256 `4628036143815e08b107ad2be8d030f95f6ad0010e9fc9fe9f5bd25caf0e28c6`). No bundled third-party classes were used. Original comments and exact source formatting are unavailable. Compare these files with the original working tree if recovered.

The reconstruction includes a checked generic property conversion in LegacyStates and bounds checks before expanding row or cell repetitions in AwsReader. The parser tests are replacements written from the documented format. The original unit tests were absent from the package.
