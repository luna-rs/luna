"""Rewrites newer models in the layout of the 377 cache."""
from cache_files import u16

CLASSIC_TEXTURES = 50
MAX_TEXTURE_TRIANGLES = 64
HIGHEST_PRIORITY = 11


def _signed_smart(data, at):
    if data[at] < 128:
        return data[at] - 64, at + 1
    return u16(data, at) - 49152, at + 2


def _corners(data, types, indices, faces):
    """The three vertices of every face."""
    result = []
    a = b = c = last = 0
    for face in range(faces):
        kind = data[types + face]
        if kind == 1:
            step, indices = _signed_smart(data, indices)
            a = step + last
            step, indices = _signed_smart(data, indices)
            last = b = step + a
        elif kind == 2:
            b = c
        elif kind == 3:
            a = c
        elif kind == 4:
            a, b = b, a
        else:
            raise ValueError(f"unknown kind of face {kind}")
        step, indices = _signed_smart(data, indices)
        last = c = step + last
        result.append((a, b, c))
    return result


def convert(data, texture_colours):
    """
    Converts a model of any newer layout.

    A face with a texture the 377 client does not have gets the average colour of that texture instead.
    """
    layout = data[-1] if data[-2] == 0xff else None
    if layout not in (0xff, 0xfe, 0xfd):
        layout = None
    separate = layout in (0xff, 0xfd)
    weights = layout in (0xfe, 0xfd)
    footer = len(data) - {None: 18, 0xff: 23, 0xfe: 23, 0xfd: 26}[layout]
    vertices, faces, triangles = u16(data, footer), u16(data, footer + 2), data[footer + 4]
    has_kinds, priority, has_alpha, has_labels = (data[footer + 5] == 1, data[footer + 6], data[footer + 7] == 1,
                                                  data[footer + 8] == 1)
    has_textures = separate and data[footer + 9] == 1
    at = footer + (10 if separate else 9)
    has_vertex_labels = data[at] == 1
    at += 2 if weights else 1
    size_x, size_y, size_z, size_indices = (u16(data, at + 2 * i) for i in range(4))
    at += 8
    size_texture_faces = 0
    if separate:
        size_texture_faces = u16(data, at)
        at += 2
    size_labels = u16(data, at) if weights else vertices if has_vertex_labels else 0

    position = 0

    def block(size):
        nonlocal position
        start = position
        position += size
        return start

    faces_if = lambda present: faces if present else 0
    if separate:
        triangle_kinds = block(triangles)
        flags = block(vertices)
        kinds = block(faces_if(has_kinds))
        types = block(faces)
        priorities = block(faces_if(priority == 255))
        labels = block(faces_if(has_labels))
        vertex_labels = block(size_labels)
        alpha = block(faces_if(has_alpha))
        indices = block(size_indices)
        textures = block(faces_if(has_textures) * 2)
        texture_faces = block(size_texture_faces)
        colours = block(faces * 2)
        x, y, z = block(size_x), block(size_y), block(size_z)
        mappings = position
    else:
        flags = block(vertices)
        types = block(faces)
        priorities = block(faces_if(priority == 255))
        labels = block(faces_if(has_labels))
        kinds = block(faces_if(has_kinds))
        vertex_labels = block(size_labels)
        alpha = block(faces_if(has_alpha))
        indices = block(size_indices)
        colours = block(faces * 2)
        mappings = block(triangles * 6)
        x, y, z = block(size_x), block(size_y), block(size_z)
    if position > len(data):
        raise ValueError("model is cut short")

    out_kinds = bytearray(faces)
    out_alpha = bytearray(data[alpha:alpha + faces]) if has_alpha else bytearray(faces)
    out_colours = bytearray(data[colours:colours + faces * 2])
    used = []

    def paint(face, colour):
        out_colours[face * 2:face * 2 + 2] = colour.to_bytes(2, "big")

    def texture_face(face, kind, texture, corners):
        if corners not in used and len(used) < MAX_TEXTURE_TRIANGLES:
            used.append(corners)
        if texture >= CLASSIC_TEXTURES or corners not in used:
            out_kinds[face] = kind & 1
            paint(face, texture_colours[texture])
        else:
            out_kinds[face] = used.index(corners) << 2 | 2 | kind & 1
            paint(face, texture)

    stored = lambda at: (u16(data, at), u16(data, at + 2), u16(data, at + 4))
    if separate:
        own_corners = None
        plain = [i for i in range(triangles) if data[triangle_kinds + i] == 0]
        next_texture_face = 0
        for face in range(faces):
            kind = data[kinds + face] if has_kinds else 0
            texture = u16(data, textures + face * 2) - 1 if has_textures else -1
            triangle = -1
            if texture >= 0 and next_texture_face < size_texture_faces:
                triangle = data[texture_faces + next_texture_face] - 1
                next_texture_face += 1
            if kind == 2 or kind == 3 and texture >= 0:
                out_alpha[face] = 255
            elif texture >= CLASSIC_TEXTURES:
                out_kinds[face] = kind
                paint(face, texture_colours[texture])
            elif texture >= 0:
                if triangle in plain:
                    corners = stored(mappings + plain.index(triangle) * 6)
                else:
                    own_corners = own_corners or _corners(data, types, indices, faces)
                    corners = own_corners[face]
                texture_face(face, kind, texture, corners)
            elif kind == 3:
                out_kinds[face] = 1
                paint(face, 0)
            else:
                out_kinds[face] = kind
    elif has_kinds:
        for face in range(faces):
            kind = data[kinds + face]
            if kind & 2:
                texture = u16(data, colours + face * 2)
                if texture >= CLASSIC_TEXTURES:
                    out_kinds[face] = kind & 1
                    paint(face, texture_colours[texture])
                else:
                    texture_face(face, kind, texture, stored(mappings + (kind >> 2) * 6))
            else:
                out_kinds[face] = kind

    write_kinds, write_alpha = any(out_kinds), any(out_alpha)
    copy = lambda start, size: data[start:start + size]
    out = bytearray(copy(flags, vertices) + copy(types, faces))
    if priority == 255:
        out += bytes(min(value, HIGHEST_PRIORITY) for value in copy(priorities, faces))
    if has_labels:
        out += copy(labels, faces)
    if write_kinds:
        out += out_kinds
    if has_vertex_labels:
        out += copy(vertex_labels, vertices)
    if write_alpha:
        out += out_alpha
    out += copy(indices, size_indices) + out_colours
    for corners in used:
        for vertex in corners:
            out += vertex.to_bytes(2, "big")
    out += copy(x, size_x) + copy(y, size_y) + copy(z, size_z)
    out += vertices.to_bytes(2, "big") + faces.to_bytes(2, "big")
    out += bytes([len(used), write_kinds, priority if priority == 255 else min(priority, HIGHEST_PRIORITY), write_alpha,
                  has_labels, has_vertex_labels])
    for size in (size_x, size_y, size_z, size_indices):
        out += size.to_bytes(2, "big")
    return bytes(out), vertices, faces
