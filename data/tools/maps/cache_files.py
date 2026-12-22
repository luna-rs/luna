"""Reads the revision 377 cache and newer Old School caches, and writes changed 377 caches."""
import bz2
import gzip
import zipfile
import zlib
from pathlib import Path

SECTOR = 520
STORES = ["main_file_cache.dat"] + [f"main_file_cache.idx{i}" for i in range(5)]


def u16(data, at):
    return data[at] << 8 | data[at + 1]


def number(data, at, size):
    return int.from_bytes(data[at:at + size], "big")


def read_chain(data, index, store, file):
    """The bytes of a file, by following its sectors. None if the index has no such file."""
    entry = index[file * 6:file * 6 + 6]
    if len(entry) < 6:
        return None
    size, sector = number(entry, 0, 3), number(entry, 3, 3)
    if size == 0 or sector == 0:
        return None
    wide = file > 0xffff
    header = 10 if wide else 8
    out = bytearray()
    part = 0
    while len(out) < size:
        block = data[sector * SECTOR:(sector + 1) * SECTOR]
        owner = number(block, 0, 4) if wide else u16(block, 0)
        if owner != file or u16(block, header - 6) != part or block[header - 1] != store:
            raise ValueError(f"file {file} of store {store} has a broken sector chain")
        out += block[header:header + min(size - len(out), SECTOR - header)]
        sector = number(block, header - 4, 3)
        part += 1
    return bytes(out)


class NewerCache:
    """A cache with reference tables: main_file_cache.dat2 and one idx file per index. Only read."""

    def __init__(self, folder):
        self.folder = Path(folder)
        self.data = (self.folder / "main_file_cache.dat2").read_bytes()
        self.indexes = {}
        self.tables = {}

    def group(self, index, group):
        if index not in self.indexes:
            self.indexes[index] = (self.folder / f"main_file_cache.idx{index}").read_bytes()
        container = read_chain(self.data, self.indexes[index], index, group)
        if container is None:
            return None
        kind, length = container[0], number(container, 1, 4)
        if kind == 0:
            return container[5:5 + length]
        body = container[9:9 + length]
        return bz2.decompress(b"BZh1" + body) if kind == 1 else gzip.decompress(body)

    def table(self, index):
        """The file ids of every group of an index."""
        if index in self.tables:
            return self.tables[index]
        data = self.group(255, index)
        protocol = data[0]
        at = 5 if protocol >= 6 else 1
        flags = data[at]
        at += 1

        def count():
            nonlocal at
            size = 4 if protocol >= 7 and data[at] & 0x80 else 2
            value = number(data, at, size) & 0x7fffffff
            at += size
            return value

        def ids(amount):
            result, last = [], 0
            for _ in range(amount):
                last += count()
                result.append(last)
            return result

        groups = ids(count())
        if flags & 1:
            at += 4 * len(groups)
        at += len(groups) * (8 + (4 if flags & 8 else 0) + (64 if flags & 2 else 0) + (8 if flags & 4 else 0))
        sizes = [count() for _ in groups]
        self.tables[index] = {group: ids(size) for group, size in zip(groups, sizes)}
        return self.tables[index]

    def files(self, index, group):
        """The files of a group by id, empty if there is no such group."""
        ids = self.table(index).get(group)
        data = self.group(index, group) if ids else None
        if data is None:
            return {}
        if len(ids) == 1:
            return {ids[0]: data}
        chunks = data[-1]
        sizes = len(data) - 1 - chunks * len(ids) * 4
        out = {file: bytearray() for file in ids}
        at = 0
        for _ in range(chunks):
            length = 0
            for file in ids:
                length += int.from_bytes(data[sizes:sizes + 4], "big", signed=True)
                sizes += 4
                out[file] += data[at:at + length]
                at += length
        return {file: bytes(content) for file, content in out.items()}


def name_hash(name):
    value = 0
    for char in name.upper():
        value = (value * 61 + ord(char) - 32) & 0xffffffff
    return value


def read_archive(data):
    """The files of a 377 archive by name hash, in their order."""
    unpacked, packed = number(data, 0, 3), number(data, 3, 3)
    whole = unpacked != packed
    data = bz2.decompress(b"BZh1" + data[6:6 + packed]) if whole else data[6:]
    count = u16(data, 0)
    at = 2 + count * 10
    files = {}
    for entry in range(2, 2 + count * 10, 10):
        size = number(data, entry + 7, 3)
        content = data[at:at + size]
        files[number(data, entry, 4)] = content if whole else bz2.decompress(b"BZh1" + content)
        at += size
    return files


def write_archive(files):
    """An archive whose files are packed one by one."""
    table, body = bytearray(len(files).to_bytes(2, "big")), bytearray()
    for name, content in files.items():
        packed = bz2.compress(content, 1)[4:]
        table += name.to_bytes(4, "big") + len(content).to_bytes(3, "big") + len(packed).to_bytes(3, "big")
        body += packed
    size = (len(table) + len(body)).to_bytes(3, "big")
    return size + size + bytes(table) + bytes(body)


class ClassicCache:
    """The 377 cache in memory, from its folder or a zip. Changes only reach the disk through write_zip."""

    MODELS, ANIMATIONS, MIDI, MAPS = 1, 2, 3, 4

    def __init__(self, source):
        source = Path(source)
        if source.is_dir():
            stores = [(source / name).read_bytes() for name in STORES]
        else:
            with zipfile.ZipFile(source) as archive:
                stores = [archive.read(name) for name in STORES]
        self.data = bytearray(stores[0])
        self.indexes = [bytearray(store) for store in stores[1:]]

    def read(self, store, file):
        return read_chain(self.data, self.indexes[store], store + 1, file)

    def unpacked(self, store, file):
        # Files end in two version bytes behind the gzip stream.
        return zlib.decompressobj(31).decompress(self.read(store, file))

    def write(self, store, file, content):
        """Appends a file in new sectors. Sectors of an older version stay behind unused."""
        index = self.indexes[store]
        if len(index) < file * 6 + 6:
            index.extend(bytes(file * 6 + 6 - len(index)))
        self.data.extend(bytes(-len(self.data) % SECTOR))
        sector = len(self.data) // SECTOR
        index[file * 6:file * 6 + 6] = len(content).to_bytes(3, "big") + sector.to_bytes(3, "big")
        for part, at in enumerate(range(0, len(content), 512)):
            following = sector + part + 1 if at + 512 < len(content) else 0
            self.data += (file.to_bytes(2, "big") + part.to_bytes(2, "big") + following.to_bytes(3, "big")
                          + bytes([store + 1]) + content[at:at + 512].ljust(512, b"\0"))

    def write_zip(self, target):
        with zipfile.ZipFile(target, "w", zipfile.ZIP_DEFLATED) as archive:
            for name, content in zip(STORES, [self.data] + self.indexes):
                # A fixed time makes the same input give the same zip.
                archive.writestr(zipfile.ZipInfo(name, (1980, 1, 1, 0, 0, 0)), bytes(content), zipfile.ZIP_DEFLATED)


class VersionList:
    """The archive that names every file on demand, with its checksum and version."""

    KINDS = {ClassicCache.MODELS: "model", ClassicCache.ANIMATIONS: "anim", ClassicCache.MAPS: "map"}

    def __init__(self, cache):
        self.cache = cache
        self.files = {name: bytearray(content) for name, content in read_archive(cache.read(0, 5)).items()}

    def __getitem__(self, name):
        return self.files[name_hash(name)]

    def count(self, store):
        return len(self[self.KINDS[store] + "_version"]) // 2

    def add(self, store, content):
        """Packs a file behind the last one of its store and returns its number."""
        file = self.count(store)
        packed = gzip.compress(content, 9, mtime=0)
        self[self.KINDS[store] + "_version"].extend((1).to_bytes(2, "big"))
        self[self.KINDS[store] + "_crc"].extend(zlib.crc32(packed).to_bytes(4, "big"))
        if store == ClassicCache.MODELS:
            index = self["model_index"]
            index.extend(bytes(file + 1 - len(index)))
        self.cache.write(store, file, packed + (1).to_bytes(2, "big"))
        return file

    def squares(self):
        index = self["map_index"]
        return {u16(index, at): (u16(index, at + 2), u16(index, at + 4)) for at in range(0, len(index), 7)}

    def set_square(self, square, terrain, objects):
        index = self["map_index"]
        entry = square.to_bytes(2, "big") + terrain.to_bytes(2, "big") + objects.to_bytes(2, "big") + b"\0"
        for at in range(0, len(index), 7):
            if u16(index, at) == square:
                index[at:at + 7] = entry
                return
        index.extend(entry)

    def save(self):
        self.cache.write(0, 5, write_archive({name: bytes(content) for name, content in self.files.items()}))
