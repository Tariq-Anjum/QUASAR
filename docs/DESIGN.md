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

The glass widget has a translucent tint, a thin light edge, and soft shadows behind the
white labels. The launcher can show the wallpaper through the whole tile. Text and icons
grow as the launcher reports more room, and the controls have at least 48 dp of touch
space at the supported sizes. The picker uses the same layout. Settings → Look → Solid
look makes the tile opaque, with dark text in the light theme and white text in the dark theme.

On Android 14–17 the launcher hosts this widget inside its own window. Android's window
blur belongs to the window owner. A blur applied to a view would blur the widget's own
content. QUASAR can use the see-through tint without reading the wallpaper. See
[Android's widget-host guide](https://developer.android.com/develop/ui/views/appwidgets/host)
and [Android's window-blur guide](https://source.android.com/docs/core/display/window-blurs).

Smart Launcher draws the compass and its blur itself. Its documented Blur Effect is under
Preferences → Global Appearance → Theme. To restore that effect for Smart Launcher's
own surfaces, set the wallpaper through Smart Launcher, let Smart Launcher capture the
wallpaper when prompted, or grant Smart Launcher ongoing wallpaper access. A capture may
need repeating after a wallpaper change. The documented third-party widget controls do not
offer backdrop blur for QUASAR. See
[Smart Launcher's blur settings](https://docs.smartlauncher.net/products/faq/changelog/6.4),
[wallpaper access options](https://docs.smartlauncher.net/products/faq/personalization/limited-access-to-wallpaper),
and [third-party widget documentation](https://docs.smartlauncher.net/work-with-smart-launcher/work-with-smart-launcher/third-party-widget-devs-apis).

A launcher could draw the blurred patch behind third-party widgets itself if it adds that feature.
A manually blurred wallpaper can give a similar look everywhere on the home screen. A future
QUASAR feature could use a wallpaper image picked by the user, but the widget only receives
its size, so the user would also have to align the patch again when it moves or the wallpaper changes.
