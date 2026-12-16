# usage: dehalf.sh WORKDIR a|b
S=/tmp/claude-0/s/821251209063/scratchpad; cd $1; export REQUESTS_CA_BUNDLE=/root/.ccr/ca-bundle.crt SSL_CERT_FILE=/root/.ccr/ca-bundle.crt
mkdir -p de$2 && timeout 590 $S/sep/bin/audio-separator l$2.wav --model_file_dir $S/sep_models -m dereverb-echo_mel_band_roformer_sdr_13.4843_v2.ckpt --mdxc_overlap 2 --output_dir de$2 --output_format WAV >de$2.log 2>&1; ls de$2
