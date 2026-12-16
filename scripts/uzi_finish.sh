# usage: uzi_finish.sh WORKDIR "a-b,..." LAYOUT
S=/tmp/claude-0/s/821251209063/scratchpad; cd $1; U=$S/models_uzi/Uzi; D=$(ffprobe -v error -show_entries format=duration -of csv=p=0 lead.wav)
O=$($S/Applio/.venv/bin/python -c "import soundfile as sf,pyloudnorm as pl;d,r=sf.read('orig.wav');print(round(pl.Meter(r).integrated_loudness(d),1))")
$S/Applio/.venv/bin/python $S/chunkconv.py dry.wav raw_uzi.wav $D $U/LilUziRVC2_e400_s13200.pth $U/added_IVF1179_Flat_nprobe_1_LilUziRVC2_v2.index "$2"
CH="highpass=f=90,equalizer=f=280:t=q:w=1.2:g=-2.5,equalizer=f=3200:t=q:w=1:g=3,highshelf=f=9000:g=2,acompressor=threshold=-20dB:ratio=3.5:attack=8:release=120:makeup=1:knee=4"
ffmpeg -nostdin -v error -y -i raw_uzi.wav -af "$CH,pan=stereo|c0=c0|c1=c0" -ar 44100 conv_uzi.wav
PUSH=3 $S/Applio/.venv/bin/python $S/multi_layout.py "$PWD" "$3" | grep -v "check lead"
T=$(python3 -c "print(max($O,-11))"); echo "target $T"
$S/Applio/.venv/bin/python $S/master.py mix_raw.wav master.wav $T 3 -3.2 | tail -1
