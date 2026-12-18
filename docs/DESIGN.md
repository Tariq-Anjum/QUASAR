# QUASAR design

## Finding a note

Notes and Pinned are one tap away. Browse groups the bin, folders, tags and note types.
Search stays within the current list. Close search to clear it.
Hold a note for pin, move and bin actions. Tap a note in the bin to restore it.
The bin has no search box because its list always returns all deleted notes.

New opens eight tiles. The tiles stack when labels need more room.
The editor keeps its tools above the keyboard. The title scrolls away with the page.
The microphone meter shows the current level. Recording again asks before replacing audio.
Moving a note to the bin offers Undo on the list.

## Look

Settings → Look separates light and dark mode from the choice of colours.
Aurora, Bloom, Mist and Mono follow the Verre liquid glass palette.
My wallpaper uses the phone's colour scheme. QUASAR never reads the picture.
Solid look makes panels opaque. Battery saver and high-contrast text also turn it on
without changing the saved choice.

## Implementation

GlassTheme supplies ink, fill, edge and backdrop colours. Four soft patches stay fixed.
Cards use a thin graduated edge and a fill. They never sample the list behind them.
The floating bar, search panel and sheets sample the scrolling layer through Backdrop.
Only one of these is visible at once. The main action uses the solid selected colour.
Press feedback springs back to rest. There is no looping decoration.

Check both themes with a long list, a blank list and a search with no results.
Try the keyboard in landscape, doubled text, right-to-left layout and TalkBack.
Check that the last item scrolls above the tools and that Back closes the open panel.
