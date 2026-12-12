- **New hook points for active foreground mode, MICOM audio mode, and camera views:**
  `framework.ModeManager` (`.new`, `.currentMode`), `framework.ModeService` (`.currentMode`) and
  `framework.ModeServiceStub` (`.asInterface`), `framework.MicomAudioManager` (`.new`, `.audioMode`), and
  `framework.PgsService` `.isReverseStatus`, `.isDrivingRearViewOn` and `.isFrontViewOn`
  in `automotive.odex` (#293).
