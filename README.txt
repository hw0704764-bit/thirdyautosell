thirdyAUTOSELL (Fabric, Minecraft 1.21.11, client-only)

BUILD (kailangan ng Java 21 + Gradle 9.2.1+ + internet):
  1. Install Gradle, or copy a Gradle wrapper into this folder
  2. Run:  gradle build
  3. Kunin ang jar sa build/libs/thirdyAUTOSELL-1.0.0.jar (yung walang "-sources")
  4. Ilagay sa .minecraft/mods kasama ng Fabric Loader + Fabric API

USE:
  Right Shift = toggle on/off (palitan sa Controls)
  Config: .minecraft/config/thirdyautosell.properties
    command = command na ise-send (default "sell")
    minDelaySec / maxDelaySec = random na pagitan ng bawat sell (default 20-45s)

NOTE: Versions are set in gradle.properties.
(https://fabricmc.net/develop). Hindi ko ito natest sa mismong server; i-check
kung ano talaga ang command/GUI ng /sell sa DonutSMP at ayusin ang "command".
