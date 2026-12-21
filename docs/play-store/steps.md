# From here to "£4 on Google Play"

0. **Make the repository private first.** `ekarthikp/android-apps` is public today. Anyone can read the source, take the finished app from the branch `apk-builds-app-unicorn-explorer` for nothing, and copy the signing key with its password. On github.com: the repository, Settings, General, scroll to Danger Zone, Change visibility. Private repositories get a monthly allowance of build time instead of unlimited free builds.
1. **Account.** Sign in at play.google.com/console. A new personal account pays a one-time fee and proves who you are.
2. **Payments profile.** Needed before an app can cost money. Play then shows your address on the page, and from 1 March 2027 a phone number too for people who sell. If you don't want your home address there, sort out a business address first.
3. **Create the app.** Name from `listing.md`, type **App**, **Paid**. Say paid now: a free app can never be changed to paid.
4. **Signing.** Upload `app.aab`. When Play App Signing asks, let **Google create the app signing key** (its own suggestion). Do not upload `signing/app.jks` as the signing key: it has been public, so someone else could sign a fake update with it. `app.aab` is signed with it only as the upload key, which Play Console can replace later under App integrity, Request upload key reset.
5. **Store page.** Text from `listing.md`, pictures from `graphics/`. For the film: upload it to YouTube as **unlisted** (or public), with ads off and no age limit, and paste its plain link (no `&t=` at the end) into Preview video. Use the wide one here; the upright one is for Shorts, Reels and WhatsApp. It starts without sound, so the words on it carry the story. Title for YouTube: *Unicorn: files and notes for Android*. Thumbnail: `graphics/film-thumbnail.jpg`. Text below it: the short description from `listing.md`.
6. **App content.** Answers from `declarations.md`, privacy policy address, two short clips.
7. **Closed test.** A personal account made after 13 November 2023 needs at least 12 testers who stay signed up for 14 days in a row before Play lets it go public. Ask 15 to 20 people, because some drop out.
8. **Ask for production.** Play asks what the testers said and what you changed. Then it reviews the app; the file access form is read by a person.

## The money

£4.00 on the page includes VAT. In the UK that leaves £3.33. Play keeps 15% of that (10% service, 5% billing, up to the first $1 million a year), so about **£2.83** reaches you for each sale. Check the VAT side with an accountant if sales grow.

## Your own phone

The Play version is signed with Google's key, so Android won't install it over the one you have now. Once, when you switch:

1. In Unicorn, open the vault and take every file out. The vault goes with the app.
2. Settings, Save my setup.
3. Uninstall. If Android offers to keep the app's data, leave that off: kept data blocks an install with another key.
4. Install from Play. The home screen offers to bring your setup back. The bin finds its files again by itself.

## The key

`signing/app.jks` still has the simple password it was made with, and it has been in a public repository. It is fine for your own test builds. It must never be the key that signs what customers install.
