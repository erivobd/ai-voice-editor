# External Remotion Render App Contract

This repository creates a ZIP project for a separate Remotion Render App. It does not render the final MP4.

Before implementing the exporter, inspect the target Render App's actual ZIP importer and template. Record required root folder/file names, Remotion version, entry point, composition ID, dimensions/FPS, exact scene JSON schema, audio paths, subtitle schema/timing units and image paths.

Do not invent compatibility. The exporter must pass a contract test using a sample ZIP accepted by the target app.
