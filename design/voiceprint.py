#!/usr/bin/env python3
"""Makes app/src/main/assets/voice/voiceprint.bin from the published CAM++ weights.

    python3 design/voiceprint.py campplus_cn_en_common.pt

The weights are the model speech_campplus_sv_zh_en_16k-common_advanced of 3D-Speaker (Alibaba). They are not
trained further. Each batch norm that follows a convolution is multiplied into it, and weights are stored as bytes
with one scale for each output. Needs numpy only. Nothing in the file is executed.
"""
import collections, io, pathlib, pickle, sys, zipfile
import numpy as np

KINDS = {'FloatStorage': np.float32, 'LongStorage': np.int64}

def load(path):
    archive = zipfile.ZipFile(path)
    root = next(n for n in archive.namelist() if n.endswith('data.pkl'))[:-len('data.pkl')]
    class Storage:
        def __init__(self, name): self.name = name
    def tensor(data, offset, size, stride, *_):
        return np.lib.stride_tricks.as_strided(data[offset:], size, [data.itemsize * s for s in stride]).copy()
    class Plain(pickle.Unpickler):
        """Only what a plain list of tensors needs."""
        def find_class(self, module, name):
            if name in KINDS: return Storage(name)
            if (module, name) == ('torch._utils', '_rebuild_tensor_v2'): return tensor
            if (module, name) == ('collections', 'OrderedDict'): return collections.OrderedDict
            raise pickle.UnpicklingError(f'{module}.{name}')
        def persistent_load(self, key): return np.frombuffer(archive.read(f'{root}data/{key[2]}'), KINDS[key[1].name])
    return Plain(io.BytesIO(archive.read(root + 'data.pkl'))).load()

def main(source):
    w, out = load(source), io.BytesIO()
    out.write(b'SWVOICE1')
    used = set()
    def take(name):
        used.add(name)
        return w[name].astype(np.float64)
    def scales(name):
        """A batch norm as x * mul + add."""
        mul = 1 / np.sqrt(take(name + '.running_var') + 1e-5)
        if name + '.weight' in w: mul *= take(name + '.weight')
        return mul, (take(name + '.bias') if name + '.bias' in w else 0) - take(name + '.running_mean') * mul
    def conv(name, norm=None):
        weight = take(name + '.weight')
        bias = take(name + '.bias') if name + '.bias' in w else None
        flat = weight.reshape(len(weight), -1)
        if norm:
            mul, add = scales(norm)
            flat = flat * mul[:, None]
            bias = add + (0 if bias is None else bias * mul)
        scale = np.maximum(np.abs(flat).max(1), 1e-12) / 127
        out.write(scale.astype('<f4').tobytes())
        out.write(np.clip(np.rint(flat / scale[:, None]), -127, 127).astype(np.int8).tobytes())
        if bias is not None: out.write(bias.astype('<f4').tobytes())
    def norm(name):
        for part in scales(name): out.write(part.astype('<f4').tobytes())
    conv('head.conv1', 'head.bn1')
    for layer in 1, 2:
        for block in 0, 1:
            p = f'head.layer{layer}.{block}.'
            conv(p + 'conv1', p + 'bn1')
            conv(p + 'conv2', p + 'bn2')
            if not block: conv(p + 'shortcut.0', p + 'shortcut.1')
    conv('head.conv2', 'head.bn2')
    x = 'xvector.'
    conv(x + 'tdnn.linear', x + 'tdnn.nonlinear.batchnorm')
    for block, layers in (1, 12), (2, 24), (3, 16):
        for layer in range(1, layers + 1):
            p = f'{x}block{block}.tdnnd{layer}.'
            norm(p + 'nonlinear1.batchnorm')
            conv(p + 'linear1', p + 'nonlinear2.batchnorm')
            for part in 'linear_local', 'linear1', 'linear2': conv(p + 'cam_layer.' + part)
        norm(f'{x}transit{block}.nonlinear.batchnorm')
        conv(f'{x}transit{block}.linear', x + 'out_nonlinear.batchnorm' if block == 3 else None)
    conv(x + 'dense.linear', x + 'dense.nonlinear.batchnorm')
    left = [n for n in w if n not in used and 'num_batches' not in n]
    assert not left, left
    target = pathlib.Path(__file__).parent.parent / 'app/src/main/assets/voice/voiceprint.bin'
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_bytes(out.getvalue())
    print(target, len(out.getvalue()))

main(sys.argv[1])
