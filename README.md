<img src="docs/assets/banner.jpg" alt="App Banner" width="100%"></img>
<p align="center"></p>
<h1 align="center"><img src="docs/assets/icon.svg" alt="App Icon" height="30" width="30">  <b>FontLens</b></h1>

<p align="center">A fully offline, open source Android font viewer and inspector app</p>

## Why FontLens?
I built FontLens because I was not happy with the other font apps, and almost all of them are closed source. I made it for my own use, and I'm publishing it in case others need it too. You are free to use it, share it and improve it.

## Features

**Library**
- Completely offline. No internet access and no special permissions required (saving a capture on Android 8–9 asks for storage access)
- Browse local font files (.ttf, .otf, .ttc) from any folders you choose, or open a font straight from another app. WOFF/WOFF2 are not supported by Android's font engine and are ignored
- Favorites, multi-select, and sorting by name, date or folder
- Powerful search with filters you can combine using `&&`:
  `sc:Bengali` (script), `la:English` (language), `ty:Bold` (style), `:var:` (variable), `:ttf:` `:otf:` `:ttc:` (format), `:dup:` and `:dup:exact` (duplicates). Autocomplete suggests commands as you type

**Preview**
- Live, editable preview with size, bold, italic and variable-font axis controls
- Font colour and backgrounds: solid colours, multi-colour gradients, seamless textures, or your own image
- Text alignment, capture the preview as an image
- Sample text picker by script and language, or your own dedicated text for fonts opened from other apps

**Inspect**
- Glyph map showing every character in the font, with search by character or Unicode value.
- Detects empty glyphs and whitespace glyphs
- Font Info: supported scripts and languages (with a configurable coverage threshold), OpenType features, variable axes, file size and path
- Metadata viewer and editor, including renaming the font file.

**Customize**
- Multiple sample texts per script and language, with configurable priority
- Light, dark and several colour themes
- Back up and restore your settings and favorites as an XML file

## Screenshots
<div><img src="docs/assets/ss1.jpg" alt="Library" width="32%"></img>
<img src="docs/assets/ss2.jpg" alt="Preview" width="32%"></img>
<img src="docs/assets/ss3.jpg" alt="Settings" width="32%"></img></div>
<div><img src="docs/assets/ss4.jpg" alt="Font Info" width="32%"></img>
<img src="docs/assets/ss5.jpg" alt="Font Metadata" width="32%"></img>
<img src="docs/assets/ss6.jpg" alt="Glyph Map" width="32%"></img></div>

## Contributing
Contributions of every kind are welcome: testing, bug reports, pull requests and donations. See [CONTRIBUTING.md](CONTRIBUTING.md) for the details.

## Development
This app is developed with the help of
- Claude AI — Coding assistance
- Termux (Android) — Version control and development
- GitHub Actions — Automated builds

No laptop or desktop computer was used in the development of this project.

## Acknowledgements
- Most of the icons in the app are from [SVG Repo](https://www.svgrepo.com/). All of them are open source.
- The seamless texture images are from the [Meshy Texture Library](https://www.meshy.ai/textures), licensed under [CC0 1.0](https://creativecommons.org/publicdomain/zero/1.0/).

## Copyright
Copyright (C) 2026 Md. Rasel Molla

FontLens is free software licensed under the [GNU General Public License (GPL)](LICENSE).
