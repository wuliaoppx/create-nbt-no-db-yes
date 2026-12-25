"""Read a world's sidecar index without opening live Minecraft data for writing."""
import argparse
import gzip
import os
import stat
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
        header = data.read(3)
        if len(header) != 3 or header[0] != 10:
            raise ValueError('not a named NBT compound')
        # The unsigned short is a byte count, not a character count. At
        # least the compound terminator must follow even an empty name.
        minimum = 4 + int.from_bytes(header[1:], 'big')
        length = 3
        last = None
        while chunk := data.read(65536):
            length += len(chunk)
            last = chunk[-1]
            if length > 512 * 1024 * 1024:
                raise ValueError('exceeds inspection limit (512 MiB uncompressed)')
        if length < minimum or last != 0:
            raise ValueError('truncated or unterminated compound')


def records(directory, keys):
    if keys:
        for key in dict.fromkeys(keys):
            yield directory / f'{key}.nbt'
    else:
        # Path.glob can swallow enumeration failures and report an empty world.
        with os.scandir(directory) as entries:
            for entry in entries:
                if entry.name.lower().endswith('.nbt'):
                    yield Path(entry.path)


def show(message, stream):
    # A path the terminal cannot represent is not a broken vault record.
    encoding = getattr(stream, 'encoding', None)
    if encoding:
        message = message.encode(encoding, errors='backslashreplace').decode(encoding)
    print(message, file=stream)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('world', type=Path, help='world directory or a backup of that directory')
    parser.add_argument('--uuid', type=reference, action='append', help='UUID or "[I;1,-2,3,-4]" (repeatable)')
    parser.add_argument('--check', action='store_true', help='stream gzip and check trailer/root marker, not Create contents')
    argv = []
    for value in sys.argv[1:]:
        if argv and argv[-1] == '--uuid' and value.startswith('-') and ',' in value:
            argv[-1] += '=' + value  # argparse treats a bare negative-leading array as an option.
        else:
            argv.append(value)
    args = parser.parse_args(argv)
    directory = args.world / 'data' / 'cart_vault'
    try:
        is_directory = stat.S_ISDIR(directory.stat().st_mode)
    except (FileNotFoundError, NotADirectoryError):
        is_directory = False
    except OSError as error:
        show(f'{directory}: scan incomplete: {error}', sys.stderr)
        return 1
    if not is_directory:
        parser.error(f'no vault directory: {directory}')
    files = size = problems = 0
    paths = records(directory, args.uuid)
    while True:
        try:
            path = next(paths)
        except StopIteration:
            break
        except OSError as error:
            show(f'{directory}: scan incomplete: {error}', sys.stderr)
            problems += 1
            break
        try:
            canonical = f'{uuid.UUID(path.stem)}.nbt'
            if path.name.lower() != canonical or path.is_symlink() or not path.is_file():
                raise ValueError('missing or not a regular UUID record')
            if args.uuid and os.name == 'nt':
                # Recover the disk spelling without enumerating the entire directory.
                actual = path.resolve(strict=True).name
                if actual.lower() == canonical:
                    path = directory / actual
            if path.name != canonical:
                target = directory / canonical
                if target.is_symlink() or not target.samefile(path):
                    raise ValueError('lowercase UUID lookup does not resolve this record')
                show(f'{path}: noncanonical case, lowercase lookup succeeds', sys.stderr)
            n = path.stat().st_size
            files += 1
            size += n
            if args.check:
                check_gzip(path)
        except (OSError, EOFError, ValueError, zlib.error) as error:
            show(f'{path}: {error}', sys.stderr)
            problems += 1
        else:
            if args.uuid:
                show(f'{path} ({n} bytes)', sys.stdout)
    print(f'{files} records, {size} compressed bytes, {problems} problems. '
          'No inventory/reference scan or Create decoding performed.')
    return int(problems != 0)


if __name__ == '__main__':
    sys.exit(main())
