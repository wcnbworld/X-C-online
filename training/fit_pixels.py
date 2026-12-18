"""Fit the PP-OCRv5 English linear head by Viterbi alignment, with frozen features.
Run from repo root with numpy, pillow, onnx, onnxruntime. Arguments: base ONNX, font directory.
Use Google Fonts Regular TTFs named after the families below (without spaces).
"""
import itertools
import random
import sys
from pathlib import Path

import numpy as np
import onnx
import onnxruntime as ort
from onnx import numpy_helper
from PIL import Image, ImageDraw, ImageFont

rng = random.Random(54)
model = onnx.load(sys.argv[1])
fonts = Path(sys.argv[2])
alphabet = [''] + model.metadata_props[0].value.splitlines() + [' ']
weights = next(t for t in model.graph.initializer if t.name == 'linear_8.w_0')
bias = next(t for t in model.graph.initializer if t.name == 'linear_8.b_0')
base = numpy_helper.to_array(weights)
offset = numpy_helper.to_array(bias)
feature = model.graph.node[-4].input[0]
model.graph.output.append(onnx.helper.make_tensor_value_info(feature, 1, [None, None, len(base)]))
options = ort.SessionOptions()
options.intra_op_num_threads = 2
session = ort.InferenceSession(model.SerializeToString(), options)
del model.graph.output[-1]
words = [w for w in Path('app/src/main/resources/gametr_en_words.txt').read_text().split()
         if w.isascii() and w.isalpha() and 4 <= len(w) <= 10]


def alignment(prob, word):
    labels = np.zeros(len(word)*2+1, dtype=int)
    labels[1::2] = [alphabet.index(c) for c in word]
    score = np.full(len(labels), -np.inf)
    score[0] = 0
    back = []
    for row in prob:
        jumps = np.stack([np.roll(score, n) for n in range(3)])
        jumps[1, 0] = jumps[2, :2] = -np.inf
        jumps[2, labels == np.roll(labels, 2)] = -np.inf
        back.append(jumps.argmax(0))
        score = jumps.max(0) + np.log(row[labels]+1e-20)
    state = len(labels)-2 + score[-2:].argmax()
    path = []
    for step in reversed(back):
        path.append(labels[state])
        state -= step[state]
    return path[::-1]


def samples(names, count):
    for _ in range(count):
        name = rng.choice(names)
        font = ImageFont.truetype(str(next(fonts.glob(name+'*'))), rng.randint(9, 19))
        word = rng.choice(words).capitalize()
        if name == 'Silkscreen':
            word = word.upper()
        x, y, right, bottom = font.getbbox(word)
        image = Image.new('L', (right-x+4, bottom-y+4), rng.randint(0, 80))
        ImageDraw.Draw(image).text((2-x, 2-y), word, font=font, fill=255, stroke_width=1, stroke_fill=0)
        width = min(640, round(image.width*48/image.height))
        image = image.resize((width, 48), Image.Resampling.BILINEAR)
        data = np.asarray(image, np.float32)/127.5-1
        batch = np.tile(data, (1, 3, 1, 1))
        prob, features = session.run(None, {session.get_inputs()[0].name: batch})
        yield features[0], alignment(prob[0], word), word


def accuracy(dataset, matrix):
    correct = 0
    for features, _, word in dataset:
        indices = (features @ matrix + offset).argmax(1)
        decoded = ''.join(alphabet[i] for i, _ in itertools.groupby(indices))
        correct += decoded == word
    return correct


train = list(samples(['Jersey10','Jersey15','PressStart2P','Silkscreen','VT323'], 1200))
valid = list(samples(['Jersey20','Jacquard12'], 200))
test = list(samples(['Jersey25'], 200))
best = base.copy()
matrix = base.copy()
score = accuracy(valid, best)
print('baseline', score)
for epoch in range(6):
    rng.shuffle(train)
    for start in range(0, len(train), 16):
        batch = train[start:start+16]
        features = np.concatenate([x for x, _, _ in batch])
        labels = np.concatenate([y for _, y, _ in batch])
        logits = features @ matrix + offset
        grad = np.exp(logits-logits.max(1, keepdims=True))
        grad /= grad.sum(1, keepdims=True)
        grad[np.arange(len(labels)), labels] -= 1
        matrix -= 0.08 * (features.T @ grad / len(labels) + 0.005*(matrix-base))
    current = accuracy(valid, matrix)
    print('validation', epoch, current, flush=True)
    if current > score:
        score, best = current, matrix.copy()
print('test / 200', accuracy(test, base), accuracy(test, best))
weights.CopyFrom(numpy_helper.from_array(best, weights.name))
onnx.checker.check_model(model)
onnx.save(model, 'app/src/main/assets/pixel.onnx')
