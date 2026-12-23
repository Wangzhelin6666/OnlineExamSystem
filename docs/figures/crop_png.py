# -*- coding: utf-8 -*-
"""把 Edge 截图导出的 PNG 裁剪到指定高度（仅去掉底部多余白边）。
只保留前 N 行 scanline，PNG 行滤波依赖上一行，裁掉尾部不影响解码，无需反滤波。
"""
import os
import struct
import sys
import zlib

HERE = os.path.dirname(os.path.abspath(__file__))
HEIGHT = {
    '01_总体架构图': 700, '02_ER图': 700, '03_类图': 660,
    '04_业务流程图': 680, '05_数据流图': 690, '06_用例图': 680, '07_界面原型图': 680,
}


def chunks(data):
    pos = 8
    while pos < len(data):
        length = struct.unpack('>I', data[pos:pos + 4])[0]
        typ = data[pos + 4:pos + 8]
        body = data[pos + 8:pos + 8 + length]
        yield typ, body
        pos += 12 + length


def chunk(typ, body):
    return struct.pack('>I', len(body)) + typ + body + struct.pack('>I', zlib.crc32(typ + body) & 0xffffffff)


def crop(path, new_h):
    data = open(path, 'rb').read()
    assert data[:8] == b'\x89PNG\r\n\x1a\n', path
    ihdr = None
    idat = b''
    others = []
    for typ, body in chunks(data):
        if typ == b'IHDR':
            ihdr = body
        elif typ == b'IDAT':
            idat += body
        elif typ != b'IEND':
            others.append(chunk(typ, body))
    w, h, depth, ctype, comp, filt, inter = struct.unpack('>IIBBBBB', ihdr)
    assert depth == 8 and inter == 0, (depth, inter)
    bpp = {0: 1, 2: 3, 4: 2, 6: 4}[ctype]
    raw = zlib.decompress(idat)
    stride = 1 + w * bpp
    assert len(raw) >= h * stride
    keep = raw[:new_h * stride]
    out = (data[:8] + chunk(b'IHDR', struct.pack('>IIBBBBB', w, new_h, depth, ctype, comp, filt, inter))
           + b''.join(others) + chunk(b'IDAT', zlib.compress(keep, 9)) + chunk(b'IEND', b''))
    open(path, 'wb').write(out)
    return w, new_h


if __name__ == '__main__':
    for name, h in HEIGHT.items():
        p = os.path.join(HERE, name + '.png')
        if os.path.exists(p):
            print(name, crop(p, h))
