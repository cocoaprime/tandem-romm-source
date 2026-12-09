# Copyright and modification notice

**Original work:** [Tandem](https://github.com/ZahakJ/tandem), created by
[ZahakJ](https://github.com/ZahakJ). Copyright © 2026 ZahakJ and the respective
upstream contributors for their contributions.

**Modified work:** Tandem with RoMM support, maintained independently by
[cocoaprime](https://github.com/cocoaprime).
Copyright © 2026 the respective RoMM integration contributors for their changes.
The original Tandem copyright and contributor credits continue to apply to the
upstream work.

## Dated changes in this fork

- **9 December 2026:** incorporated upstream Tandem 0.14.3 through
  `7fbdd1574a26e081b5fb172b48485afa52616c5d`, including its public Handbook content.
  Preserved the RoMM API compatibility, transport, downloads, updater and Home-return fixes;
  adapted RoMM navigation to the new layouts and kept bundle validation ahead of native-folder detection.

- **6 December 2026:** preserve Home selection after closing RoMM game details,
  bound platform-grid focus scrolling and recover missing focus during held controller input.

- **6 December 2026:** refresh the RoMM Home catalogue once after device sleep or
  primary display sleep, with shared wake detection for dual-screen use.

- **3 December 2026:** added opt-in HTTP RoMM connectivity for trusted LAN and encrypted
  VPN routes including Tailscale and Twingate. Added explicit protocol selection, server-bound
  approval, transfer revocation, HTTPS enforcement for unrelated services and notification fixes.

- **26 November 2026:** incorporated upstream Tandem 0.9.0 changes through
  `3330eb0f12d39f240b9a12d566678c522d460d5e`. Preserved RoMM and fork-only updates,
  adapted settings and multi-disc handling, and added RoMM bug-report redaction.

- **22 November 2026:** incorporated upstream Tandem changes through
  `653229da392c25536c97fd39112e571e03a69121` (0.8.0 and subsequent app-library,
  sound and community-look updates). Adapted the existing RoMM integration to
  the new settings, localization and Home UI while preserving the fork's updater.
- **16 November 2026:** added optional RoMM 5.4.1 settings, token-based
  authentication, a connection test, and remote library browsing with metadata and artwork.
- **17 November 2026:** added downloads into local platform folders, destination
  selection, metadata and cover import, and integration with Tandem's Home library.
- **18 November 2026:** added parallel and background downloads, support for
  multi-file games across compatible platforms, and local-first Home search and ordering.

- **18 November 2026:** updated the GitHub release feed for this fork and added
  support for the stable `Tandem-RoMM.apk` asset name.

See the [repository history](https://github.com/cocoaprime/tandem-romm-source/commits/main/)
for individual changes and contributor credits.

## License and warranty

Tandem with its RoMM modifications is free software. You may redistribute
and modify it under the GNU General Public License, version 3 or (at your
option) any later version published by the Free Software Foundation
(**GPL-3.0-or-later**).

This software is provided without warranty, including the implied warranties
of merchantability and fitness for a particular purpose, to the extent
described in the license. The complete GNU GPL version 3 is in [LICENSE](LICENSE).

Third-party components retain their applicable notices and terms. The Nunito
font is distributed under the [SIL Open Font License](app/src/main/assets/licenses/OFL-Nunito.txt).
Game titles and artwork in screenshots belong to their respective owners.

## Source for APKs

Get source for this fork from [tandem-romm-source](https://github.com/cocoaprime/tandem-romm-source).
For an APK distributed by this project, use the source archive or exact source
revision listed with that build. A different revision or the upstream Tandem
repository may lack the changes included in that APK.

When redistributing the modified source, preserve the copyright, license and
warranty notices, include the GPL text, and identify your changes and their dates.
When redistributing binaries, provide their complete Corresponding Source under
the GPL through one of its permitted methods. For online downloads under
section 6(d), give recipients equivalent access to that source at no extra
charge. See [sections 4–6 of the GNU GPL v3](https://www.gnu.org/licenses/gpl-3.0.html#section4).
