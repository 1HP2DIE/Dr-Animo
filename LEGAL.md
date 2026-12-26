# Legal notice, lawful use & takedowns

_Last updated: 26 December 2026. Versioned with the project; material changes are dated here and summarised in
the release notes._

> **Short version.** Dr Animo is a **general-purpose media client**: a video player, a local library and a
> catalogue browser. This repository and its APKs **contain no media, no subtitles, no catalogue and no
> third-party endpoints**. It is not a streaming service, not a download site, and not a proxy. You choose
> which sources to connect it to, and **you are responsible for using it only with content you own or are
> otherwise authorised to access** under the law that applies to you. Do not use it to infringe copyright,
> to bypass paywalls or access controls, or to redistribute files you are not allowed to share. This page
> is not legal advice.

---

## 1. What the project is — and what it is not

| | |
|---|---|
| **Is** | Source code (MIT licence) for an Android media client — Media3/ExoPlayer playback, a local Room catalogue, search/filters, subtitles, a download-for-offline feature, and a per-user session for web video services. The same category of software as a browser, VLC or a media player. |
| **Is not** | A website or app that provides, hosts, streams, mirrors, indexes, transcodes or proxies media. There is no server, no CDN, no relay and no database of titles operated by this project. |
| **Ships empty** | No video, no audio, no subtitle text, no artwork library, no catalogue, no source endpoints. Every title, poster, stream and subtitle is requested at runtime by the device from a source the user configured, over the user's own connection. |
| **Has no accounts** | No sign-up, no login, no analytics SDK, no advertising ID, no server-side log of what anyone watched. Progress, history, favourites and settings stay in the app's local database on the device. |
| **No affiliation** | Not affiliated with, endorsed by, sponsored by or licensed by any studio, broadcaster, platform, distributor or rights holder — including Cartoon Network, Warner Bros. Discovery and the *Ben 10* franchise (the mascot is a fan reference). Titles, characters, logos and artwork belong to their owners and any third-party name is used only for identification. |

### 1.1 Source configuration is not content

A build of the APK may be given a list of third-party source endpoints by whoever builds it. That
configuration:

- is **not part of this repository** — it is supplied locally in a git-ignored file and packaged into the
  built APK;
- contains **no media** — only addresses used to query a source the user has chosen;
- is **not operated, maintained, vetted or endorsed by this project** — those third parties are
  independent and outside our control; their availability, legality and terms are their own responsibility
  and yours to check before use.

A build with no configuration starts with an empty catalogue, plays nothing, and calls no source.

### 1.2 Downloads

The download feature saves a copy of a stream to the user's own device for **personal offline viewing**.
It is provided on the condition that you use it only for content you are entitled to download and that no
third-party terms or law forbid it. Downloaded files must not be redistributed, uploaded, shared or
otherwise communicated to anyone else. Do not use this feature to build a library of unauthorised copies.

---

## 2. Acceptable use

You agree to use Dr Animo only in compliance with applicable law. In particular, you must **not** use the
software or its outputs to:

1. reproduce, distribute, communicate, perform or make available copyrighted works (video, audio, subtitles,
   artwork, text) without the authority of the rightsholder or a legal exception;
2. circumvent a paywall, subscription, password, DRM or other technical access control — including by
   using the app to defeat an access-restriction or to make a gated work accessible where the operator did
   not permit it;
3. break the terms of use of any third-party service you connect the app to;
4. interfere with, overload, spam or attack any server (the app paces requests and is intended to be a
   polite client);
5. redistribute downloaded files, or share the app's output or configuration with others for unlawful
   purposes;
6. create, share or upload material that is unlawful in your jurisdiction;
7. misrepresent the software as an official product of, or as endorsed by, any studio, platform or rights
   holder.

If you do not have the right to access a particular title from a particular source, **do not watch or
download it**. Use an authorised source instead (an official app, a rental/purchase service, a library, or
content you already own).

---

## 3. Copyright, third-party services and trademarks

- **No content is hosted here.** If you find a title, film, episode, subtitle or artwork inside the app,
  it was fetched at runtime from a source you configured, on your device. The project has no copy to delete
  or license, and grants no license to any work it retrieves.
- **Third-party services.** Any service, site, API or CDN the app requests is governed by that operator's
  own terms, privacy policy and usage rules. You are responsible for reading and following them. Their
  availability, accuracy and legality is outside this project's control; they may change or disappear at
  any time.
- **Trademarks.** All names, logos and brands — including the web-video services the hub uses, catalogue
  metadata services, subtitle services and any studio or franchise names — are the property of their
  respective owners and are referenced solely for identification, commentary or interoperability. No
  endorsement, sponsorship, affiliation or partnership is claimed or implied.
- **The MIT licence** covers this project's source code only. It does **not** grant, and should not be
  read as granting, any right in third-party content, media, trademarks, service marks or services.

---

## 4. Takedowns / notices of infringement

### 4.1 Where to send a notice

**Content is not on this project's servers.** A takedown must go to the party that actually serves the file:

1. **The host of the content** — resolve the domain that serves the stream (`dig +short <domain>`,
   `whois <domain>`), then contact the hosting provider or CDN named in the whois record or response
   headers (`server:`, `cf-ray:`). That is the only party that can suspend the material.
2. **GitHub** — for anything inside this repository, the release files, the website or the APK itself, use
   GitHub's copyright process: <https://github.com/contact/dmca>. GitHub notifies the account holder and we
   comply with the outcome.

There is **no email address and no takedown desk** for this project. The repository is the only contact
surface.

### 4.2 What a notice should contain

To let the project act on a notice about something it can control (for example a specific configured
endpoint, or repository material), include:

- identification of the work you say is protected and the rights you hold (or are authorised to act for);
- the exact URL, endpoint, file path or release asset concerned, with enough detail to locate it;
- your name, contact information and a statement that the information is accurate and, under penalty of
  perjury, that you are the owner or authorised to act on the owner's behalf;
- a statement that you have a good-faith belief the use is not authorised by the rightsholder, its agent
  or the law;
- your physical or electronic signature (if you are sending a formal notice).

### 4.3 What the project will do — and will not do

- **Will not:** remove, alter or hold content it does not host; forward, investigate or act as an
  enforcement agent for third parties; disclose anything about the people who use the app (there is
  nothing to disclose); answer takedown mail at an address that does not exist.
- **Voluntarily:** if a rights holder points at **one specific configured endpoint** and the claim is
  straightforward, that endpoint can be dropped from the shipped configuration — configuration, not app
  logic — as a courtesy, not a legal duty.
- **Withdrawn builds:** if GitHub removes a release after its own process, the download mirror on the
  project site is pulled with it. No removed build is offered for download.
- **Repeat sources:** sources tied to repeated valid complaints are not re-added.
- **No data to preserve:** the project holds no logs of what anyone watched or downloaded, so there is
  nothing to preserve, disclose or delete.

### 4.4 Counter-notice

If you believe material you posted was removed by mistake or misidentification, you may send a
counter-notice to GitHub at <https://github.com/contact/dmca> (or to the host that removed it), including
your contact details, identification of the removed material and its prior location, a statement under
penalty of perjury that you have a good-faith belief the removal was the result of mistake or
misidentification, and your consent to jurisdiction of the appropriate court. The project will follow
GitHub's or the host's process and will not restore anything contrary to their decision.

### 4.5 Safe harbour

This project does **not** claim the safe harbour of 17 U.S.C. § 512 or any equivalent intermediary
provision (DMCA, EU DSA, UK eCommerce Regulations or similar). It is not a service provider hosting user
content; it simply publishes source code.

---

## 5. Privacy, data and security

- No account, no advertising ID, no analytics SDK, no tracking network calls added by the app.
- Local-only data: catalogue rows, watch progress, history, favourites, settings and downloaded files live
  on the device. Uninstalling the app removes them.
- Network requests go **directly from the device to the source the user configured** over the user's own
  connection. The project operates no proxy or relay and receives no copy.
- Builders: never commit real configuration, passwords or signing keys. See `.gitignore` and
  `secrets/providers.example.properties`; leaking a configuration is your risk, not a licence to use a
  source unlawfully.
- The app is provided as-is; see §6–§8.

---

## 6. Disclaimer of warranties

To the maximum extent permitted by applicable law, the software and any accompanying material are provided
**"AS IS" and "AS AVAILABLE"**, without warranty of any kind, express or implied, including but not limited
to warranties of merchantability, fitness for a particular purpose, title, non-infringement, accuracy,
availability or uninterrupted operation. Some jurisdictions do not allow the exclusion of implied
warranties, so parts of this section may not apply to you; in that case the exclusions apply to the
greatest extent permitted.

The project does not warrant that any configured source is lawful, accurate, available or free from
malicious content, nor that the software will meet your requirements.

## 7. Limitation of liability

To the maximum extent permitted by applicable law, the authors, contributors and distributors of Dr Animo
will not be liable for any direct, indirect, incidental, special, consequential, exemplary or punitive
damages (including loss of data, profits, revenue, goodwill or business interruption) arising out of or in
connection with your use of, or inability to use, the software — including any use of the software with
content, sources or material you were not authorised to access — even if advised of the possibility of
such damages. Nothing in this notice limits liability that cannot be limited by law.

## 8. Your responsibility and indemnity

You use the software at your own risk. You are solely responsible for (a) the sources you configure and
information you enter, (b) the content you view or download, (c) complying with the copyright,
broadcasting, consumer and other laws and the third-party terms that apply to you, and (d) the
consequences of any infringing or unlawful use you make of the software. To the extent permitted by law,
you agree to indemnify and hold harmless the authors and contributors from claims arising out of your
own use.

## 9. Export, sanctions and local law

The software is a general-purpose media player. You are responsible for ensuring its acquisition and use
complies with export-control, sanctions and other laws in your jurisdiction. Nothing in this notice
authorises use in any place or manner where that use is unlawful.

## 10. Changes, severability and governing terms

- This notice is versioned with the repository and may be updated; the date above changes when it does. The
  current version is the file in the default branch.
- If any part of this notice is held unenforceable, the remaining parts remain in effect.
- The MIT licence (`LICENSE`) governs the source code and is the only licence granted by this project.
  There is no license or permission granted for any third-party content, service or trademark.
- **This page is not legal advice.** If you are a rightsholder, a builder or a user with a legal question,
  consult a qualified lawyer in your jurisdiction.

**Published version:** <https://1hp2die.github.io/Dr-Animo/dmca.html> · [`docs/dmca.html`](docs/dmca.html)
