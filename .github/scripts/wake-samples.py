"""Generate CI-only PCM fixtures; no network or microphone is used by the tests."""
from pathlib import Path
import sys

import numpy as np
from piper_tts import PiperVoice, SynthesisConfig
import sentencepiece
import sherpa_onnx

work, model, out = map(Path, sys.argv[1:])
assets = out / 'test-assets'
assets.mkdir(parents=True, exist_ok=True)
sp = sentencepiece.SentencePieceProcessor(model_file=str(work / model / 'bpe.model'))
print('HEY JARVIS tokens:', sp.encode('HEY JARVIS', out_type=str))
voice = PiperVoice.load(str(work / 'test-voice.onnx'))
clips = {}
for speaker in (0, 1, 2, 3, 4, 5):
    config = SynthesisConfig(speaker_id=speaker, noise_scale=0.0, noise_w_scale=0.0)
    for label, text in [('wake', 'Hey Jarvis.'), ('negative', 'Hey James, what time is it?'),
                        ('ordinary', 'Open settings and show the battery.')]:
        audio, = voice.synthesize(text, syn_config=config)
        samples = np.frombuffer(audio.audio_int16_bytes, dtype='<i2')
        pcm = np.interp(np.arange(0, samples.size, audio.sample_rate / 16000), np.arange(samples.size), samples)
        pcm = np.pad(pcm, (8000, 16000)).astype('<i2')
        pcm.tofile(assets / f'{label}-{speaker}.pcm')
        clips[f'{label}-{speaker}'] = pcm.astype('float32') / 32768

root = out / 'assets' / 'wake'
for sequence in dict.fromkeys([' '.join(sp.encode('HEY JARVIS', out_type=str)), '▁HE Y ▁JA R VI S',
                               '▁HE Y ▁JA R V IS', '▁HE Y ▁JA R V I S', '▁HE Y ▁ J AR VI S']):
    for score, threshold in [(2.0, 0.12), (2.5, 0.18), (3.0, 0.25), (3.5, 0.25), (4.0, 0.3)]:
        kws = work / 'keyword.txt'
        kws.write_text(f'{sequence} :{score} #{threshold} @HEY_JARVIS\n')
        detector = sherpa_onnx.KeywordSpotter(tokens=str(root / 'tokens.txt'), encoder=str(root / 'encoder.onnx'),
            decoder=str(root / 'decoder.onnx'), joiner=str(root / 'joiner.onnx'), keywords_file=str(kws),
            num_threads=1, num_trailing_blanks=1)
        hits = []
        for name, samples in clips.items():
            stream = detector.create_stream()
            stream.accept_waveform(16000, samples)
            while detector.is_ready(stream):
                detector.decode_stream(stream)
                if detector.get_result(stream):
                    hits.append(name)
                    break
        print('Detection:', sequence, score, threshold, hits)
