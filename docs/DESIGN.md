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
My wallpaper shows the Android home wallpaper behind the app. QUASAR never reads or stores the picture.
Solid look makes panels opaque. Battery saver and high-contrast text also turn it on
without changing the saved choice.

## Implementation

Built-in backgrounds share a single drawing layer across the main screens.
Cards sample that layer as they move, with refraction at the edges and no blur.
Android draws the home wallpaper in a separate window. In that mode cards let the
wallpaper show through a tint. They cannot refract its pixels. Dialogs use their own
window and do not sample a different window's layer.
The floating bar, search panel and sheets sample the scrolling layer through Backdrop.
The bottom bar and New button use a clear lens so notes remain visible as they scroll behind them.
The selected tab and New button use a translucent tint unless Solid look is on.
Press feedback springs back to rest. There is no looping decoration.

Check both themes with a long list, a blank list and a search with no results.
Try the keyboard in landscape, doubled text, right-to-left layout and TalkBack.
Check that the last item scrolls above the tools and that Back closes the open panel.

## Home-screen widget

The launcher shows the current wallpaper through the widget and its buttons. The rounded
double rim adds depth. Android draws the wallpaper separately, so its pixels are not bent.
The widget follows the launcher theme. Settings → Look → Solid look makes its base opaque.
Changing the wallpaper needs no app refresh, image permission or timer.
