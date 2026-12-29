"""Generate CI-only PCM fixtures; no network or microphone is used by the tests."""
from pathlib import Path
import sys

import numpy as np
from piper_tts import PiperVoice, SynthesisConfig
import sentencepiece

work, model, out = map(Path, sys.argv[1:])
assets = out / 'test-assets'
assets.mkdir(parents=True, exist_ok=True)
sp = sentencepiece.SentencePieceProcessor(model_file=str(work / model / 'bpe.model'))
tokens = ' '.join(sp.encode('HEY JARVIS', out_type=str))
keyword = Path('app/src/main/assets/wake/keywords.txt').read_text(encoding='utf-8')
assert keyword.startswith(tokens + ' '), 'Wake keyword does not match the bundled tokenizer'
voice = PiperVoice.load(str(work / 'test-voice.onnx'))
for speaker in (0, 1, 2, 3, 4, 5):
    config = SynthesisConfig(speaker_id=speaker, noise_scale=0.0, noise_w_scale=0.0)
    for label, text in [('wake', 'Hey Jarvis.'), ('negative', 'Hey James, what time is it?'),
                        ('ordinary', 'Open settings and show the battery.')]:
        audio, = voice.synthesize(text, syn_config=config)
        samples = np.frombuffer(audio.audio_int16_bytes, dtype='<i2')
        pcm = np.interp(np.arange(0, samples.size, audio.sample_rate / 16000), np.arange(samples.size), samples)
        pcm = np.pad(pcm, (8000, 16000)).astype('<i2')
        pcm.tofile(assets / f'{label}-{speaker}.pcm')
