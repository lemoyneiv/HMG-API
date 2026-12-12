- **Relocatable recipes: a patch that writes a table branch is refused.** The Thumb-2 decoder
  in the engine's site finder (and `tools/sitefind.py`) read `tbb [pc, rX]` and `tbh [pc, rX]`
  as an `ldrd` literal load, so a plain patch writing one inside its site was accepted as if it
  moved with the site; a jump table is read where it sits, so on another build it would read the
  wrong table. `ldrd` literal is now told apart by its encoding (P:W not 00) and table branches
  are refused, as they were meant to be. Off-car only.
