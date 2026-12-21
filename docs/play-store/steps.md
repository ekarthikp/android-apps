# From here to "£4 on Google Play"

1. **Account.** Sign in at play.google.com/console. A new personal account pays a one-time fee and proves who you are.
2. **Payments profile.** Needed before an app can cost money. Play then shows your address on the page, and from 1 March 2027 a phone number too for people who sell. If you don't want your home address there, sort out a business address first.
3. **Create the app.** Name from `listing.md`, type **App**, **Paid**. Say paid now: a free app can never be changed to paid.
4. **Signing.** Upload `app.aab`. When Play App Signing asks, choose **use an existing key** and give it `signing/app.jks`. Then the Play version can update the one already on your phone. With a new key you would have to uninstall first.
5. **Store page.** Text from `listing.md`, pictures from `graphics/`.
6. **App content.** Answers from `declarations.md`, privacy policy address, two short clips.
7. **Closed test.** A personal account made after 13 November 2023 needs at least 12 testers who stay signed up for 14 days in a row before Play lets it go public. Ask 15 to 20 people, because some drop out.
8. **Ask for production.** Play asks what the testers said and what you changed. Then it reviews the app; the file access form is read by a person.

## The money

£4.00 on the page includes VAT. In the UK that leaves £3.33. Play keeps 15% of that (10% service, 5% billing, up to the first $1 million a year), so about **£2.83** reaches you for each sale. Check the VAT side with an accountant if sales grow.

## The key

`signing/app.jks` still has the simple password it was made with. It signs every update you will ever ship, so keep a copy somewhere safe and do not make the repository public.
