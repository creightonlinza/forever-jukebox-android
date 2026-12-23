# Strings for a native-speaker check

Each line: unit id, final text, the reviewer's question.


## es

Address: informal (tú): web_human, Spotify and YouTube Music Spanish use tú.

- `main/strings_common.xml#common_faq` — “Preguntas frecuentes” — Over 18 characters if this is a button or tab label; check fit.
- `main/strings_core.xml#loading_samples` — “Cargando samples” — Is 'samples' clear to general users, or is 'sonidos' better?
- `main/strings_dialogs.xml#tuning_title` — “Ajuste fino” — Tab title: is 'Ajuste fino' natural for the branch-settings tab, or is 'Ajuste' clear enough?
- `main/strings_dialogs.xml#tuning_ramp_speed` — “Velocidad de transición de ramas” — The setting controls how fast the jump probability climbs after a jump; is 'transición' clear, or is 'aumento' better? QA: the back-translation reads "Branch transition speed", which names a crossfade, not the climb of the jump probability. Both drafts used "aumento"/"incremento". "transición" is the live web text, so a change needs the web string changed too. If changed, change faq_tune_probability and onboarding_tuning_branch_probability_body in the same edit (candidate: "Velocidad de aumento de ramas").
- `main/strings_faq.xml#faq_playlists_intro` — “Las playlists te permiten poner varias pistas en cola y pasar de una a otra desde la pantalla Escuchar.” — 'Escuchar' must equal the label of the Listen screen or tab; that label is not in this packet.
- `main/strings_faq.xml#faq_playlists_manage` — “Toca el icono de la playlist en la pantalla Escuchar para elegir pistas, quitarlas o vaciar la lista. Los controles de anterior y siguiente recorren la playlist, y las playlists se guardan automáticamente.” — 'Escuchar' must equal the Listen screen label.
- `main/strings_playback.xml#playback_finish_track` — “Finalizar la canción” — "Finish out the track" means: stop branching and play to the natural end. Does "Finalizar la canción" read as "stop the song now"? Candidate: "Reproducir hasta el final". Live web text, so change both platforms or neither.
- `main/strings_viewmodel.xml#playlist_added` — “Añadida a la playlist.” — Gender of the implicit subject differs between toasts: "Añadida a la playlist." (pista) vs "Añadido a Favoritos" / "Eliminado de Favoritos" (web, masculine default). Choose one convention for track toasts; both forms are live web text.
- `main/strings_viewmodel.xml#error_search_max_track_length` — “La duración máxima de pista para este servidor es de %1$s minutos.” — Check that the code formats the decimal by locale (7,5).
- `full/strings_full.xml#top_tracks_recent@one` — “Última reproducida (%1$d)” — Does 'Última reproducida (1)' read well as the heading for one track?

## pt

Address: informal (você + imperative): Spotify, YouTube Music and Android pt-BR all address the user as 'você'.

- `main/strings_common.xml#common_faq` — “Dúvidas” — Is 'Dúvidas' clear as the FAQ tab label, or is 'FAQ' preferred?
- `main/strings_dialogs.xml#settings_sleep_timer` — “Timer de sono” — QA: back-translation reads 'Timer de sono' as an anglicism. Is it the wording pt-BR users know from Spotify or YouTube Music, or is 'Timer para dormir' / 'Timer de suspensão' more natural? A change applies to the glossary term (also 'duração do timer').
- `main/strings_dialogs.xml#tuning_ramp_speed` — “Velocidade da rampa de ramificação” — Is 'Velocidade da rampa de ramificação' clear for how fast the jump chance rises from min to max?
- `main/strings_viewmodel.xml#error_search_max_track_length` — “A duração máxima de faixa neste servidor é de %1$s minutos.” — Code formats the number; does it use the device locale (7,5 in pt-BR)?
- `full/strings_full.xml#top_tracks_all_time` — “Todos os tempos” — Sub-tab of 15 chars; does it fit next to 'Em alta' and 'Recentes'?
- `full/strings_full.xml#top_tracks_recent@one` — “Última tocada (%1$d)” — Is 'Última tocada (1)' acceptable next to 'Últimas 25 tocadas'?

## de

Address: informal (du): the web app uses du ('versuche es', 'deine Favoriten'), as Spotify and YouTube Music DE do.

- `main/strings_core.xml#audio_modes_cowbell` — “Mehr Kuhglocken” — Web uses plural 'Mehr Kuhglocken'; the German meme form is usually singular 'Mehr Kuhglocke'. Change both platforms?
- `main/strings_dialogs.xml#navigation_listen` — “Anhören” — Is 'Anhören' clear as a tab name, or is 'Hören' better? Live web text, so change both platforms or neither.
- `main/strings_dialogs.xml#tuning_ramp_speed` — “Sprungpfad-Rampengeschwindigkeit” — 32 characters as a slider label; check that it wraps cleanly on a narrow phone.
- `main/strings_faq.xml#faq_playlists_intro` — “Mit Playlists kannst du mehrere Songs einreihen und auf dem Wiedergabebildschirm zwischen ihnen wechseln.” — 'Wiedergabebildschirm' stands for the 'Listen' screen; if the app shows a tab name for it, use that name.
- `main/strings_faq.xml#faq_playlists_manage` — “Tippe auf dem Wiedergabebildschirm auf das Playlist-Symbol, um Songs auszuwählen, zu entfernen oder die Liste zu leeren. Mit den Zurück- und Vor-Tasten springst du durch die Playlist. Playlists werden automatisch gespeichert.” — Same 'Listen screen' question as faq_playlists_intro.
- `main/strings_viewmodel.xml#error_search_max_track_length` — “Die maximale Songlänge für diesen Server beträgt %1$s Minuten.” — Developer: %1$s can be '7.5'; German readers expect '7,5'. Format the number per locale in code.
- `full/strings_full.xml#top_tracks_all_time` — “Aller Zeiten” — QA: 'Aller Zeiten' (web exact) is a genitive fragment as a standalone sub-tab label next to 'Trending' and 'Zuletzt gespielt'. Suggest 'Gesamt' on both platforms? ('Allzeit' from the drafts means 'always' in standard German.)
- `full/strings_full.xml#favorites_create_new_code` — “Neuen Synchronisierungscode erstellen” — 37 characters as a button label; check it fits or wraps on a narrow phone.
- `full/strings_full.xml#favorites_share_hint` — “Diesen Code auf einem anderen Gerät eingeben, um zu synchronisieren.” — QA: web uses infinitive hints in the Favorites Sync dialog ('... eingeben'); the rest of the Android text uses the du-imperative ('Gib diesen Code auf einem anderen Gerät ein, um zu synchronisieren.'). Align both platforms to du-imperative?
- `full/strings_full.xml#favorites_enter_hint` — “Den 3-Wort-Synchronisierungscode eingeben, um deine Favoriten abzurufen.” — QA: same as favorites_share_hint; infinitive plus 'deine' mixes styles. Du-imperative: 'Gib den 3-Wort-Synchronisierungscode ein, um deine Favoriten abzurufen.' Change both platforms?

## fr

Address: informal (tu): Spotify FR and Deezer FR use tu; both drafts agree; buttons use the infinitive as in Android FR.

- `main/strings_dialogs.xml#settings_clear_cache` — “Vider le cache (%1$s)” — Size value is formatted in code (e.g. "12MB"); French expects "12 Mo".
- `main/strings_playback.xml#play_export_saved` — “Enregistré dans le dossier Music sous le nom %1$s” — Confirm the Files app shows "Music" (not "Musique") on a French device.
- `main/strings_policies.xml#favorites_update_saved_tuning` — “Mettre à jour les réglages” — Is the shorter label clear enough in the favorite menu?
- `main/strings_viewmodel.xml#error_search_max_track_length` — “La durée maximale d'un morceau sur ce serveur est de %1$s minutes.” — Code formats the number with a decimal point ("7.5"); French expects "7,5".
- `main/strings_dialogs.xml#settings_language_system` — “Langue du système” — Check against the Android FR per-app language picker wording.

## ja

Address: formal (です・ます polite form): Spotify and YouTube Music JP write UI sentences in polite form; Japanese has no informal-you choice in UI text.

- `main/strings_core.xml#audio_modes_vaporwave` — “Vaporwave” — Latin Vaporwave beside Nightcore/LoFi; is ヴェイパーウェイヴ expected by Japanese users?
- `main/strings_core.xml#audio_modes_cowbell` — “カウベル増量” — Is カウベル増量 the right playful label for More Cowbell, or is モアカウベル preferred?
- `main/strings_dialogs.xml#navigation_listen` — “聴く” — Is '聴く' natural as a tab label next to the nouns 'ホーム' and '検索'?
- `main/strings_dialogs.xml#tuning_title` — “調整” — Tab title 調整: is it clear enough alone for the branch settings tab, or is チューニング preferred by users?

## From the device check (Pixel_8, 2026-12-01)

- ja `settings_loading_sounds` — the line break leaves one character alone ("…有効にす / る"). Is a shorter wording natural?
- ja `export_title` — the title breaks inside "エクスポート". Is a shorter title natural?
- de `tuning_*` slider labels use the web term "Sprungpfad-…"; they need two lines on a phone.
