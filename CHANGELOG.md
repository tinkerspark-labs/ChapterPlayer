# Changelog

What changed in each tester build, newest first.

## 0.5.22 (25 December 2026)
**New**
- **Servers behind Cloudflare Access:** Audiobookshelf, Jellyfin and Plex servers protected by Cloudflare Access can now be added. In Cloudflare Zero Trust create a service token, and give the application a policy with the action **Service Auth** that includes that token. The app asks for the Client ID and Client Secret when you add the server; use an https address.
- The full backup carries these tokens.
- Not yet checked: playing through a redirect on iPhone.
- **Level volume** (Settings, Playback): Light or Strong brings quiet speech and loud passages closer together.
- **Equaliser:** presets for a clearer voice, less bass or less hiss.
- Level volume and the equaliser need Android 9 or later and are off until you choose them. Not on iPhone.
- **Shorter Playback settings:** each choice is one row that opens a popup.

**Fixed**
- **Merge with, search box:** typing no longer loses letters or sends the cursor back while the list is still working out its matches.
- **Box sets in a series list:** a box set now sits where its first book belongs.
- **"Sign in again" on a book page** now says which server.

## 0.5.21 (22 December 2026)
**New**
- **Update inside the app:** when a newer version is out, a pop-up offers **Update now**, **Skip** or **Later**. Update now downloads the file and hands it to Android, which asks you to confirm. Nothing installs without your tap. The first time, Android also asks you to allow installs from ChapterPlayer; switch it on and come back.
- **Settings, About, App updates:** the check runs when the app opens and about twice a day in the background (switch it off there), and **Download app updates in the background** (off by default) gets the file ready ahead of your tap.
- This only works between versions with the new app ID. If you still have the old app, install the new one by hand as described under 0.5.18.
- Not checked yet: updating with no prompt on Android 12 and newer, which needs two real releases.

## 0.5.18 (14 December 2026)
**Read this before you do anything**
- **Do not uninstall ChapterPlayer yet.** This update installs over the app you have, so you can back everything up before moving to the new app ID in 0.5.19.
- **1. Update** to this version.
- **2.** Open Settings, Back up and restore, tap **Save backup file** and choose a password. Keep the file somewhere you can find it, such as Downloads or your cloud drive.
- **3. Wait for 0.5.19.** Install it (it appears as a second app), and before adding any server tap **Restore from file**. Check your books, then uninstall the old app.
- **Audiobookshelf:** save the file and restore it close together, and do not use the old app in between. Otherwise you may need to sign in again.

**New**
- **Full backup:** a file with your servers and sign-ins, listening history, bookmarks, favourites and settings, locked with your password. Downloads and home screen widgets are not in it.

## 0.5.17 (13 December 2026)
**New app ID**
- This version installs as a new app. Its moving steps are replaced by the ones under 0.5.18: do not uninstall the old app before you have saved a backup file.

**Fixed**
- **Less battery use:** the app no longer keeps using the processor while nothing is playing, which could make Android close it.

**Under the hood**
- The problem report now shows which app asked to play or pause, to help explain unexpected pauses.

## 0.5.16 (13 December 2026)
**Fixed**
- **Starting a book played the wrong one:** after the app had been idle for a while, or had just been opened, choosing a book could play the last book you listened to instead. The book you choose now plays.

**Under the hood**
- Large parts of the app were split into smaller pieces. Nothing should look or work differently; tell us if something does.

## 0.5.15 (10 December 2026)
**New**
- **Update check:** Settings, About has a "Check for updates" button, and the app also checks by itself when it opens, at most once a day (switch it off under "Check once a day"). When a newer version exists, a message shows what is new with a Download button that opens the file in your browser; tap it there to install over the current one. It reads the public ChapterPlayer releases page and sends nothing about you or your phone. Choosing Later keeps the daily check quiet about that version.

## 0.5.14 (10 December 2026)
**New**
- **Your yearly recap:** swipeable cards of your year in listening: hours, the books you finished on a shelf, your most listened book, your longest run and series finished. Share any card as a picture, or hide titles and covers first. It shows on Home from 1 December and stays under Statistics; a year with under an hour has none.
- **Hide a series from Next in your series:** long-press a tile and choose Hide. It stays off until you listen to that series again; Undo is on the message.

**Fixed**
- **Full player:** the bottom row (speed, sleep timer, bookmarks, history, up next) is no longer covered by the three-button navigation bar.

## 0.5.13 (9 December 2026)
**New**
- **Next in your series (Home):** a shelf shows the next book to get in each series you have started, with a link that searches for it in Audible. It needs "Missing books in a series" in Settings, Library, which is off until you turn it on.
- **Missing books for Jellyfin and Plex too:** if your Audiobookshelf server finds nothing for a series, or you do not use one, the series name alone goes to Audible's public catalogue (no sign-in, nothing else sent). Settings, Library says so.
- **Jellyfin series:** books that carry the Dust Jacket plugin's series tags now show their series and position, so Go to series, the series page and Next in series work for them. A boxed set marked as books 1 to 3 counts as each of them.

**Fixed**
- **Boxed sets named like "Saga #1-3":** the series page now reads them as the series "Saga" covering books 1 to 3, so the missing books show.

**Under the hood**
- Updated Kotlin to 2.5.0, Compose to 1.13 and other libraries; built against Android 37.1.

## 0.5.12 (8 December 2026)
**New**
- **Missing books in a series:** turn it on in Settings, Library (it is off until you do). A series page then lists the books you do not have yet, in order, with a link that searches for each one in Audible. Once you have started a series, a "Next in series" card at the top shows the book to get next. It exists because owning two books of five and hunting for the rest by hand is tedious. Your Audiobookshelf server looks the series up, so only the series name and author leave the app, to your own server. Pick your country's Audible store in the same place (it starts from your phone's region). A boxed set such as "Books 1-3" counts as each book it holds.
- **Version history:** Settings, About, Version history lists what changed in every release, and why, so you can read back without leaving the app.
- **Tablets:** on a wide screen the pages now keep a readable width, centred, instead of stretching across the whole screen. Phones look the same.

**Fixed**
- **Downloads:** when the server does not allow the account to download (a Jellyfin account without the download permission, for example), the message now says so and what to do, instead of just "the server refused".

## 0.5.10 (8 December 2026)
**Fixed**
- **Listen widget with large text:** at a large system font size the widget now drops its extra lines (author, time left, progress) and shrinks the cover so the title and buttons are never cut off.
- **Report a problem** now says whether Android lets the app run in the background without limits (to help with playback that stops overnight), and notes when the Plex account lookup was refused and the saved address was used.

## 0.5.9 (8 December 2026)
**Fixed**
- **Resuming a downloaded book is much faster:** it starts playing from the files on the phone at once instead of waiting several seconds for the server (about 0.7 s instead of 6.7 s in a test). The server's listening session opens in the background a moment later.
- **Report a problem** now shows how long each step of starting a book took, to help find slow starts.

## 0.5.8 (7 December 2026)
**Fixed**
- **Downloads from Audiobookshelf:** the "lists this book's audio twice" check now needs every file to have a twin, so a book cut into equal parts is never refused by mistake.
- **Report a problem:** a download that stops for good now adds which file it stopped at and why.

## 0.5.7 (5 December 2026)
**Fixed**
- **Downloads from Audiobookshelf:** when the server lists a book's audio twice (a library that holds two copies of every book), the download now stops at once and says so: "The server lists this book's audio twice. Remove the duplicate files in Audiobookshelf." Before, it ran to 50% and failed with "The file is no longer on the server", and Try again failed at once. A file the server lists but cannot find now says "The server lists a file it cannot find. Check the book's files on the server."

## 0.5.6 (29 November 2026)
**New**
- **Sort:** the Library has a Sort button next to Filter: Recently added, Recently played, Title, Author, Length, Release year and Date downloaded, with Reverse order. Release year fills in after a refresh (pull down on the Library).
- **Download the next book:** Settings, Downloads and offline. While a book is nearly finished, the next one (from Up next, else the rest of its series) is downloaded. A second choice removes a finished book's download by itself, as soon as it is finished or a week after you last played it. Both are off until you choose.
- **Choose which finished downloads to remove:** tap Remove finished downloads to see the books it recommends (the one played longest ago first), all ticked. Untick any and remove the rest.
- **A shorter Downloads page:** each choice is one row that opens a list.
- **Merge with... lists the likeliest book first,** with a note such as "Likely the same book, same author".
- **Remove from Continue Series:** long-press a tile on Home's Continue Series shelf and choose Remove from Continue Series. The series comes back when you listen to it again, or at once with Undo.
- **Playback options:** Settings, Playback. Rewind a little when you resume after a pause (Off, Normal, Long); sleep timer extras (shake to add 10 minutes, fade the volume out, an Add 10 minutes button); skip silence; volume boost.

**Fixed**
- **Android Auto plays the downloaded copy.** A book that several servers have always starts from the copy on your phone in the car, instead of a server that may be out of reach ("couldn't find the media").
- **Plex after its address changes:** the app finds the server's new address by itself.

## 0.5.5 (24 November 2026)
**New**
- **Android Auto:** ChapterPlayer now opens in the car. Home lists your recent and downloaded books, and Library has Series, Authors, Narrators, Collections and All books. Continue and Play start your book from where you were. If the app stopped itself after 10 minutes of not playing, pressing Play in the car loads your last book again instead of doing nothing.
- **Speed per book:** each book remembers its own playback speed.
- **Skip lengths:** Settings, Playback. Choose how far the back and forward buttons skip.
- **First-run guide and What's new:** a short guide the first time you open the app, and a What's new sheet after an update.
- **Back up and restore:** Settings. Save your app settings and progress to a file and restore them later.
- **Listening across copies:** when you add a second server, an optional setting (off by default) carries your place between copies of the same book.
- **Jellyfin:** sign in with Quick Connect (a code you approve on another device), and download Jellyfin books for offline listening.
- **Safer sign-in:** the app asks before you sign in over plain http to a public address, and marks http servers.
- **Ask before removing a server:** it tells you what goes and what stays.
- **Wider screens:** settings pages and Add Server stay in a readable column, and Home, Library, Book details and the player use the space on tablets and large text sizes.
- **Widgets:** the skip buttons and the cover are kept before the title is squeezed.
- **One small icon:** every notification wears the app's own small icon.

**Fixed**
- **Books written with a different author format now merge.** "Last, First" and "First Last", authors listed in another order, and a title or initial left out, are treated as the same author, so the same book on Audiobookshelf, Plex and Jellyfin shows as one entry.
- **Plex albums with an empty title** now show the real name instead of "Unknown Title".
- A "mark as finished" that was interrupted is sent again instead of dropped, and closing a session after marking a book finished no longer brings back the old place.
- The What's new sheet keeps its Got it button above the navigation bar.
- Android Auto no longer drops the connection a second after it opens.

**Under the hood:** the release build now keeps only the code it needs, and release APKs are built and signed from a tag.

## 0.5.4 (18 November 2026)
**New**
- **Font choice:** Settings, Appearance, Font: Classic (the look you know), Bookish, Inter, Manrope, Lexend, or the phone's own font.
- **Report a problem:** Settings, About. Shares a text report (app and phone version, your servers by kind, the last sync, the last crash). Addresses, names and passwords are removed, and nothing is sent unless you choose where. A long press on the version line opens the book-level Diagnostics page.
- **Keep playing overnight:** Settings, Listening. If Android may stop the app in the background at night, this row says so and opens Android's battery screen so you can allow it. The first time a book plays on such a phone, the app asks once.
- **Report a problem now also says why playback stopped:** it adds Android's own record of why it ended the app, and a short playback journal (when playback started, paused and why, with the place in the book; no book names). Please send it after a night where playback stopped.
- **Jellyfin sends your place back:** listening to a Jellyfin book now updates its place and played state in Jellyfin, and Mark as finished and Mark as not finished work on Jellyfin too.
- **Mark as finished returns the book to the start (0:00), and the page offers Play again.** Playing a finished book again makes it not finished, on the phone and on your servers.

**Fixed**
- After restoring the app from a phone backup, books no longer claim to be downloaded when their files are gone; they show Try again.
- Downloads: Android 15 stops a long download after 6 hours in the background. The app now pauses the queue, tells you ("Downloads paused"), and carries on when you open it.
- Starting a book from a widget or the car while Android refuses audio now pauses and shows "Tap to keep listening" instead of stopping silently.
- Lists, the car and the widgets share one merged library, so a long listening session does less work in the background.

**Under the hood:** the app now targets Android 16 (required for Google Play).

## 0.5.3 (12 November 2026)
**New**
- **Jellyfin as a third kind of server:** browse, stream and resume books from Jellyfin, because many people keep their audiobooks there next to Audiobookshelf and Plex.
- **Listen widget:** a home-screen widget with the cover, title and play controls, so a book can be paused or resumed without opening the app.
- **Play from the widget:** Play now starts the book without opening the app. The three widgets share one midnight look.

## 0.4.1 (7 November 2026)
**Fixed**
- **Add Server:** the keyboard no longer hides the fields you are typing in.
- **Library:** your filters are remembered, and the Collections row scrolls sideways.
- **Licence:** the app now ships its open-source licence.

## 0.4.0 (7 November 2026)
**New**
- **Plex:** browse, play and download from Plex, so a library on Plex works like one on Audiobookshelf.
- **One library for all servers:** the same book on two servers shows once, and you choose which copy to play or download.
- **Favourites, Up next and selecting several books:** keep the books you love, line up what to play next, and download or remove many at once.
- **New icon and a navy dark theme** for a calmer look in the evening.

## 0.3.0 (25 October 2026)
**New**
- **Downloads and offline listening:** download a book and play it with no network, because audiobooks are often heard where there is no signal.
- **Widgets:** home-screen widgets for the book you are on.

## 0.2.0 (24 October 2026)
**New**
- **Android Auto:** browse and play your books from the car screen, so the phone can stay in your pocket while you drive.

## 0.1.0 (14 October 2026)
**First version**
- The app moved onto one shared code base (Android first), so an iPhone version can follow.
