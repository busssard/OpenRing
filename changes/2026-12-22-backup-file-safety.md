* Saving a backup or export over a file that already exists now empties that file first, so a smaller backup never keeps the old file's last bytes (such a file could look damaged when you need it). If the place you picked cannot do that and old bytes stay, the save says it failed and removes the file; pick a new file name instead.
* A backup that runs out of memory now says it was not saved instead of closing the app. A file that could not be opened at all is left as it was.
* Import from drip: picking a large file that is not a drip export (a video, a photo) now says the file is too large instead of closing the app. Files up to 8 MB are read, far more than ten years of drip.
* Find my ring no longer freezes while a restore or going back to a copy runs.
