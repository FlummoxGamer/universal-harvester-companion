## v2.4.192 (Build 262)

### Features & Improvements
- **Flash-Free Dark & AMOLED Web Engine**: Eliminated light-to-dark page load flashes using disk-cached compiled dark stylesheets and a brief theme-matched paint hold, upgraded color parsing to full CSS Color 4 (`oklch`, `oklab`, `lab`, `lch`, `color()`, `color-mix()`, `light-dark()`, and dynamic opacity utilities), added Shadow DOM and idle light-island darkening for modern interactive web apps, and refined AMOLED mode with a true `#000000` black canvas paired with subtle `#0A0B0E` / `#12151C` elevated cards.
- **Readable Search AI Cards & Text Highlights**: Automatically enforces high WCAG text contrast on highlighted search snippets, `<mark>` passages, and AMOLED search AI overview containers immediately upon load without needing to switch apps.
- **Seamless First-Search Transition**: Submitting a search or URL on a fresh blank tab now keeps the Home screen visible with a live top loading bar until the webpage's first paint is ready, removing the temporary black screen.
- **Smoother Heavy Interactive Webpages**: Pauses non-critical background page sweeps during active typing, taps, dropdown interaction, and scrolling, and disables redundant theme-color observers while Force Dark is active for fluid frame pacing on complex widgets.
- **Redesigned 3-Dot Menu Ergonomics**: Moved the Browser menu navigation and zoom bar to the bottom for comfortable one-handed thumb reach, positioned the Settings pill directly below the top four quick actions on both Browser and Home menus, removed colored tints from Settings, Add to Home, and inactive menu icons, and refined card spacing and dividers.

### Bug Fixes
- **System Back Button Navigation Fix**: Replaced the legacy navigation host with a pure Compose app router so pressing the phone's Back button or edge-back gesture always steps backward through webpage history reliably instead of jumping straight to Home.
- **Stability & Coroutine Hardening**: Eliminated forced non-null crash points in browser viewport, download notifications, and update metadata, fixed swallowed coroutine cancellations in search and wallpaper caching, and removed dead navigation code.
