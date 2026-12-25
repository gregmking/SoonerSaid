# Sooner Said privacy policy

Effective December 24, 2026.

Sooner Said has no accounts, no ads, no analytics and no crash reporting. The developer receives no data from it.

## What stays on your phone

Your API keys, settings, list of names and terms, a count of the seconds you dictated this month, what the services last
said about your plan and what is left of it, and what kind of thing went wrong with your last dictation, if anything,
are kept in the app's private storage. So are your last ten dictations as they were typed, so that you can copy them
again. You can clear them under "Recent dictations". What you dictate where an app asks keyboards not to remember, such
as in a private browser tab, isn't added to them, unless it could only be sent later. All of this is left out of
Android's backups and transfers to a new phone.

Recordings are held in memory only while a dictation is being handled, or for a few seconds after you cancel one, so that
you can undo that. One that couldn't be sent is saved in the app's private storage. It is sent when there is a connection
again, and deleted as soon as it goes through or you delete it under "Recent dictations".

The app writes how long each dictation took, and any errors, to Android's system log. It never logs what you said.

## What leaves your phone

Everything below goes over an encrypted connection, using your own keys and under your own accounts with these services.

- **[ElevenLabs](https://elevenlabs.io/privacy-policy), when you dictate.** It receives your voice from when you tap the
  opening quote mark until you finish or cancel, up to 50 characters before the cursor, your language setting, and your
  list of names and terms.
- **[Groq](https://groq.com/privacy-policy), only if you add a Groq key.** To clean up what you said and fit it in, it
  receives the transcript, up to 300 characters before the cursor and 100 after it, the name of the app you are typing in,
  the kind of field and its label, and your list of names and terms. Parts of a transcript may be sent while you are still
  talking. When ElevenLabs can't transcribe a recording, for example because your credit has run out, Groq receives the
  recording as well, with your language setting.

When the page with your keys is open, each key is also sent to its own service to check that it works. While the main
screen is open, your ElevenLabs key is used to ask ElevenLabs for your plan and how much of it is used.

Like any online service, both see your phone's IP address. How long they keep what you send, and what they use it for, is
up to their terms and your account settings with them.

## The accessibility service

Android calls Sooner Said's keyboard button an accessibility service. The app uses it to see when a keyboard is open, show
the button on it, read the text next to the cursor so that what you say fits in, and type what you said.
Password fields are never read, and the button is hidden there. If a text field goes away before your words are ready, they
are copied to the clipboard so you can paste them.

## Changes and questions

A changed policy is posted here with a new date. For questions, open an issue at
[github.com/gregmking/SoonerSaid](https://github.com/gregmking/SoonerSaid/issues).
