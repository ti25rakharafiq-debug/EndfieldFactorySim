#!/usr/bin/env python3
"""Downscale generated PBR textures to mobile-friendly dimensions without extra packages."""
import binascii
import glob
import json
import os
import struct
import zlib

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ASSETS = os.path.join(ROOT, 'android', 'assets')
MODEL_TEXTURE_SIZE = 256
FLOOR_TEXTURE_SIZE = 512


def png_chunk(kind, data):
    return struct.pack('>I', len(data)) + kind + data + struct.pack('>I', binascii.crc32(kind + data) & 0xffffffff)


def decode_png(data):
    if data[:8] != b'\x89PNG\r\n\x1a\n':
        raise ValueError('invalid PNG signature')
    offset = 8
    compressed = []
    while offset < len(data):
        length = struct.unpack_from('>I', data, offset)[0]
        kind = data[offset + 4:offset + 8]
        chunk = data[offset + 8:offset + 8 + length]
        offset += length + 12
        if kind == b'IHDR':
            width, height, depth, color_type, compression, filtering, interlace = struct.unpack('>IIBBBBB', chunk)
        elif kind == b'IDAT':
            compressed.append(chunk)
        elif kind == b'IEND':
            break
    if depth != 8 or color_type not in (2, 6) or interlace != 0:
        raise ValueError('only non-interlaced 8-bit RGB/RGBA PNG textures are supported')

    channels = 3 if color_type == 2 else 4
    stride = width * channels
    raw = zlib.decompress(b''.join(compressed))
    rows = []
    previous = bytearray(stride)
    cursor = 0
    for _ in range(height):
        filter_type = raw[cursor]
        cursor += 1
        scanline = bytearray(raw[cursor:cursor + stride])
        cursor += stride
        for i in range(stride):
            left = scanline[i - channels] if i >= channels else 0
            above = previous[i]
            upper_left = previous[i - channels] if i >= channels else 0
            if filter_type == 1:
                predictor = left
            elif filter_type == 2:
                predictor = above
            elif filter_type == 3:
                predictor = (left + above) // 2
            elif filter_type == 4:
                p = left + above - upper_left
                pa, pb, pc = abs(p - left), abs(p - above), abs(p - upper_left)
                predictor = left if pa <= pb and pa <= pc else above if pb <= pc else upper_left
            elif filter_type == 0:
                predictor = 0
            else:
                raise ValueError('unsupported PNG filter')
            scanline[i] = (scanline[i] + predictor) & 255
        rows.append(scanline)
        previous = scanline
    return width, height, channels, rows


def resize_png(data, maximum):
    width, height, channels, rows = decode_png(data)
    if width <= maximum and height <= maximum:
        return data
    scale = min(maximum / float(width), maximum / float(height))
    new_width = max(1, int(round(width * scale)))
    new_height = max(1, int(round(height * scale)))
    output = bytearray()
    for y in range(new_height):
        source_y = min(height - 1, int((y + 0.5) * height / new_height))
        row = rows[source_y]
        output.append(0)
        for x in range(new_width):
            source_x = min(width - 1, int((x + 0.5) * width / new_width))
            start = source_x * channels
            output.extend(row[start:start + channels])
    header = struct.pack('>IIBBBBB', new_width, new_height, 8, 2 if channels == 3 else 6, 0, 0, 0)
    return b'\x89PNG\r\n\x1a\n' + png_chunk(b'IHDR', header) + png_chunk(b'IDAT', zlib.compress(output, 6)) + png_chunk(b'IEND', b'')


def optimize_glb(path):
    with open(path, 'rb') as source:
        raw = source.read()
    magic, version, total_length = struct.unpack_from('<III', raw)
    if magic != 0x46546C67 or version != 2 or total_length != len(raw):
        raise ValueError('invalid GLB: ' + path)
    offset = 12
    document = None
    binary = None
    while offset < len(raw):
        length, kind = struct.unpack_from('<II', raw, offset)
        chunk = raw[offset + 8:offset + 8 + length]
        offset += 8 + length
        if kind == 0x4E4F534A:
            document = json.loads(chunk.decode('utf-8'))
        elif kind == 0x004E4942:
            binary = chunk
    if document is None or binary is None:
        raise ValueError('missing GLB JSON or BIN chunk: ' + path)

    replacements = {}
    for image in document.get('images', []):
        view_index = image.get('bufferView')
        if view_index is None:
            continue
        view = document['bufferViews'][view_index]
        start = view.get('byteOffset', 0)
        payload = binary[start:start + view['byteLength']]
        scaled = resize_png(payload, MODEL_TEXTURE_SIZE)
        if len(scaled) < len(payload):
            replacements[view_index] = scaled

    if not replacements:
        return
    compacted = bytearray()
    for index, view in enumerate(document['bufferViews']):
        if view.get('buffer', 0) != 0:
            raise ValueError('unexpected external GLB buffer in ' + path)
        start = view.get('byteOffset', 0)
        payload = replacements.get(index, binary[start:start + view['byteLength']])
        while len(compacted) % 4:
            compacted.append(0)
        view['byteOffset'] = len(compacted)
        view['byteLength'] = len(payload)
        compacted.extend(payload)
    while len(compacted) % 4:
        compacted.append(0)
    document['buffers'][0]['byteLength'] = len(compacted)
    json_chunk = json.dumps(document, separators=(',', ':')).encode('utf-8')
    json_chunk += b' ' * ((4 - len(json_chunk) % 4) % 4)
    binary_chunk = bytes(compacted)
    output = struct.pack('<III', 0x46546C67, 2, 12 + 8 + len(json_chunk) + 8 + len(binary_chunk))
    output += struct.pack('<II', len(json_chunk), 0x4E4F534A) + json_chunk
    output += struct.pack('<II', len(binary_chunk), 0x004E4942) + binary_chunk
    temporary = path + '.tmp'
    with open(temporary, 'wb') as target:
        target.write(output)
    os.replace(temporary, path)


def optimize_floor_texture(path):
    with open(path, 'rb') as source:
        original = source.read()
    optimized = resize_png(original, FLOOR_TEXTURE_SIZE)
    if len(optimized) < len(original):
        temporary = path + '.tmp'
        with open(temporary, 'wb') as target:
            target.write(optimized)
        os.replace(temporary, path)


def main():
    for path in glob.glob(os.path.join(ASSETS, 'models', '**', '*.glb'), recursive=True):
        optimize_glb(path)
    for path in glob.glob(os.path.join(ASSETS, 'textures', 'floor_*.png')):
        optimize_floor_texture(path)


if __name__ == '__main__':
    main()
