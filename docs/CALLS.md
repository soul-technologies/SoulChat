# Calls

Voice first, video capped for a 4 GB phone, and honest behaviour rather than a promise of no drops.

## Transport

- WebRTC (org.webrtc via a maintained Android build), one peer connection per call, audio-only by
  default; video starts only when the caller asks for it and is capped at 480p / 15 fps with a bitrate
  ceiling around 600 kbps.
- Signalling rides the existing relay socket, inside the same end-to-end sealed envelopes as messages,
  so the relay carries no call setup it can read and no media at all.
- ICE servers: public STUN, plus TURN from **Metered Open Relay** (free, 20 GB/month, no card). The
  app fetches credentials only when a direct path fails, and falls back to peer-only with a visible
  note if the free relay is unavailable.

## Network changes and reconnection

- On a network change the app calls `restartIce()` on the live peer connection and re-exchanges the
  offer inside the sealed channel; audio resumes in a second or two.
- If the connection dies, the app retries for 30 seconds before ending the call, and both sides show
  "reconnecting" rather than a silent freeze.
- What cannot be promised: a handoff between Wi-Fi and mobile always interrupts audio briefly, and a
  carrier that rebinds the public address mid-call forces a renegotiation. The app recovers; it does
  not pretend nothing happened.

## Phone limits

- 4 GB device: audio-only calls are the default and are cheap. Video is opt-in per call, capped, and
  the app refuses to start video while another heavy task (a voice-note transcription, for example) is
  running.
- Calls need the app exempt from the phone's battery saver to ring while it is closed; that is a phone
  setting, not a server cost, and the app says so the first time a call is missed.
