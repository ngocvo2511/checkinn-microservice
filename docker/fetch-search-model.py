"""Downloads the embedding model used by hotel text search into docker/search-model.

Run from the backend root:  python -X utf8 docker/fetch-search-model.py [--full-precision]

- About 125 MB, once. Files that already have the expected checksum are not downloaded again.
- A file with another checksum is never installed.
- --full-precision fetches the 470 MB variant into docker/search-model-full, only for comparing results.
"""
import argparse
import hashlib
import os
import urllib.request
from pathlib import Path

DOCKER = Path(__file__).resolve().parent
REPOSITORY = 'intfloat/multilingual-e5-small'
REVISION = '614241f622f53c4eeff9890bdc4f31cfecc418b3'
TOKENIZER = ('sentencepiece.bpe.model', 'onnx/sentencepiece.bpe.model',
             'cfc8146abe2a0488e9e2a0c56de7952f7c11ab059eca145a0a727afce0db2865')
VARIANTS = {
    'int8': ('search-model', ('model.onnx', 'onnx/model_qint8_avx512_vnni.onnx',
                              'dd476dd0c2514e9b9be83aeb3853fac0763e0bdf4a71645407587d77c48a2d88')),
    'fp32': ('search-model-full', ('model.onnx', 'onnx/model.onnx',
                                   'ca456c06b3a9505ddfd9131408916dd79290368331e7d76bb621f1cba6bc8665')),
}


def digest(path):
    value = hashlib.sha256()
    with path.open('rb') as file:
        while block := file.read(1 << 20):
            value.update(block)
    return value.hexdigest()


def fetch(folder, name, source, expected):
    target = folder / name
    if target.is_file() and digest(target) == expected:
        print(f'{name}: already present')
        return
    partial = folder / (name + '.partial')
    url = f'https://huggingface.co/{REPOSITORY}/resolve/{REVISION}/{source}'
    print(f'{name}: downloading', flush=True)
    try:
        with urllib.request.urlopen(url, timeout=60) as response, partial.open('wb') as file:
            while block := response.read(1 << 20):
                file.write(block)
        if digest(partial) != expected:
            raise SystemExit(f'{name}: checksum mismatch, nothing was installed')
        # The service runs as another user inside the container.
        partial.chmod(0o644)
        os.replace(partial, target)
    finally:
        partial.unlink(missing_ok=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument('--full-precision', action='store_true')
    variant = 'fp32' if parser.parse_args().full_precision else 'int8'
    folder_name, model = VARIANTS[variant]
    folder = DOCKER / folder_name
    folder.mkdir(exist_ok=True)
    fetch(folder, *TOKENIZER)
    fetch(folder, *model)
    (folder / 'version.txt').write_text(f'multilingual-e5-small-{variant}@{REVISION[:8]}\n', encoding='ascii')
    print(f'Ready: {folder}')


if __name__ == '__main__':
    main()
