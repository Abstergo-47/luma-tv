# Wallpapers

Ten 3840 × 2160 WebP photos that Luma's wallpaper picker offers for download. They are not inside the APK: when the
picker opens, Luma lists this folder through the GitHub API and downloads a photo only when it is chosen, checking its
size, Git hash and WebP header first. The TV shows them at up to 1920 × 1080.

## Source and licence

These files are copied unchanged from the [Plume Launcher](https://github.com/aradhyas8/Plume_Launcher) project's
`wallpapers/` folder, which is licensed under the
[GNU General Public License v3.0](https://www.gnu.org/licenses/gpl-3.0.html). They remain under that licence, separate
from the MIT licence that covers the rest of this repository.

## Adding a photo

Add a `.webp` file to this folder on `main`. Start the name with a number for its place in the list: letters, numbers,
underscores and hyphens only (`11_Future_Sunset.webp` shows as **Future Sunset**). Keep each file under 50 MB. No app
release is needed: the picker finds it the next time it opens.
