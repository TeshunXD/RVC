# Ain't Playing
Source stems: aintplaying.

| Time | Vocal |
|---|---|
| 0:00-0:10.7 | Original lead |
| 0:10.7-0:37.6 | NBA YoungBoy |
| 0:37.6-1:14.7 | Lil Uzi |
| 1:14.7-1:40.0 | NBA YoungBoy |
| 1:40.0-2:04.1 | Carti |
| 2:04.1-end | Original lead |

Original lead = uncleaned. Each converted section level-matched to the original singer there.

NO echo removal on this song: the de-echo tool mistook most of this heavily effected vocal for echo
(removed part -14.4 LUFS vs cleaned part -20.2), which put the original singer into the backing and
starved the models. So every model converts the original lead directly, one section at a time,
and the backing is only the song's own backing vocals.
All models: index 0.8, protect 0.2, pitch 0. Master: no limiter; soft clipper at -9.9 LUFS (original).
