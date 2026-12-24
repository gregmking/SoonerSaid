# Sooner Said privacy policy

Effective December 24, 2026.

Sooner Said has no accounts, no ads, no analytics and no crash reporting. The developer receives no data from it.

## What stays on your phone

Your API keys, settings, list of names and terms, and a count of the seconds you dictated this month are kept in the
app's private storage. They are left out of Android's backups and transfers to a new phone. Recordings are held in memory
only while a dictation is being handled, and are never saved to a file.

The app writes how long each dictation took, and any errors, to Android's system log. It never logs what you said.

## What leaves your phone

Everything below goes over an encrypted connection, using your own keys and under your own accounts with these services.

- **[ElevenLabs](https://elevenlabs.io/privacy-policy), when you dictate.** It receives your voice from when you tap the
  opening quote mark until you finish or cancel, up to 50 characters before the cursor, your language setting, and your
  list of names and terms.
- **[Groq](https://groq.com/privacy-policy), only if you add a Groq key and leave paragraphs and lists on.** It receives
  transcripts of 20 words or more, or shorter ones that sound like a list, and your list of names and terms. Parts of a
  transcript may be sent while you are still talking.

Like any online service, both see your phone's IP address. How long they keep what you send, and what they use it for, is
up to their terms and your account settings with them.

## The accessibility service

Android calls Sooner Said's keyboard button an accessibility service. The app uses it to see when a keyboard is open, show
the button on it, read the text next to the cursor so that spacing and capitals come out right, and type what you said.
Password fields are never read, and the button is hidden there. If a text field goes away before your words are ready, they
are copied to the clipboard so you can paste them.

## Changes and questions

A changed policy is posted here with a new date. For questions, open an issue at
[github.com/gregmking/SoonerSaid](https://github.com/gregmking/SoonerSaid/issues).
