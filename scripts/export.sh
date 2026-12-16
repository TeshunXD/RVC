# usage: export.sh WORKDIR "Title" Album track outdir "notes text"
S=/tmp/claude-0/s/821251209063/scratchpad; R=/home/user/RVC; cd $1; D="$R/Music/$3"; O=$R/output/$5; mkdir -p "$D" $O
for e in flac mp3; do a="-c:a flac -sample_fmt s32"; [ $e = mp3 ] && a="-b:a 320k"; ffmpeg -nostdin -v error -y -i master.wav -metadata title="$2" -metadata artist=teshun -metadata album="$3" -metadata track=$4 $a "$D/$2.$e"; done
for f in lead_layout backing_layout; do ffmpeg -nostdin -v error -y -i $f.wav -c:a flac $O/$f.flac; done
printf '%s\n' "$6" > $O/NOTES.md
ffmpeg -nostdin -i "$D/$2.mp3" -af ebur128=peak=true -f null - 2>&1 | grep Peak: | tail -1
cd $R && git add -A Music output scripts && git commit -qm "Add $2 to $3 as track $4

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>
Claude-Session: https://claude.ai/code/session_01RKTbWjhgVvWXyugqdpS5uV" && (git push -q -u origin ccr-cfab9487-ar9myr 2>&1 || (git fetch origin ccr-cfab9487-ar9myr && git merge --no-edit FETCH_HEAD && git push -u origin ccr-cfab9487-ar9myr)) | grep -iv "warning\|lfs" | tail -1; git status -sb | head -1
