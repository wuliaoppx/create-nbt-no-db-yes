"""Read a world's sidecar index without opening live Minecraft data for writing."""
import argparse
import gzip
import sys
import uuid
import zlib
from pathlib import Path


def reference(text):
    try:
        if ',' in text:
            parts = text.strip().removeprefix('[I;').removesuffix(']').split(',')
            if len(parts) != 4:
                raise ValueError
            return uuid.UUID(bytes=b''.join(int(p).to_bytes(4, 'big', signed=True) for p in parts))
        return uuid.UUID(text)
    except (OverflowError, ValueError) as error:
        raise argparse.ArgumentTypeError('expected a UUID or four signed integers') from error


def check_gzip(path):
    with gzip.open(path, 'rb') as data:
        if data.read(1) != b'\x0a':
            raise ValueError('not a named NBT compound')
        length = 1
        while chunk := data.read(65536):
            length += len(chunk)
            if length > 512 * 1024 * 1024:
                raise ValueError('exceeds inspection limit (512 MiB uncompressed)')
        if length < 4:
            raise ValueError('truncated compound')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('world', type=Path, help='world directory or a backup of that directory')
    parser.add_argument('--uuid', type=reference, action='append', help='UUID or "[I;1,-2,3,-4]" (repeatable)')
    parser.add_argument('--check', action='store_true', help='stream gzip and check trailer/root marker, not Create contents')
    args = parser.parse_args()
    directory = args.world / 'data' / 'cart_vault'
    if not directory.is_dir():
        parser.error(f'no vault directory: {directory}')
    if args.uuid:
        paths = (directory / f'{key}.nbt' for key in dict.fromkeys(args.uuid))
    else:
        paths = directory.glob('*.nbt')
    files = size = problems = 0
    for path in paths:
        try:
            if str(uuid.UUID(path.stem)) != path.stem or path.is_symlink() or not path.is_file():
                raise ValueError('missing or not a regular UUID record')
            n = path.stat().st_size
            files += 1
            size += n
            if args.check:
                check_gzip(path)
            if args.uuid:
                print(f'{path} ({n} bytes)')
        except (OSError, EOFError, ValueError, zlib.error) as error:
            print(f'{path}: {error}', file=sys.stderr)
            problems += 1
    print(f'{files} records, {size} compressed bytes, {problems} problems. '
          'No inventory/reference scan or Create decoding performed.')
    return int(problems != 0)


if __name__ == '__main__':
    sys.exit(main())
