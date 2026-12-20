#!/usr/bin/env python3
"""Every Kotlin source balances its braces, and no member falls out of its class.

CI is the only Kotlin compiler for the app, so a stray brace left by an edit
costs a full CI round. This scans each file (skipping strings, chars, comments
and string templates) and fails when depth goes below zero, does not end at
zero, or an `override` appears at the top level.
"""
import pathlib, re, sys

ROOT = pathlib.Path(__file__).resolve().parent.parent

def scan(text):
    depth, paren, i, n, line = 0, 0, 0, len(text), 1
    stack = []  # string kinds and template depths
    problems = []
    line_start = True
    while i < n:
        c = text[i]
        if c == '\n':
            line += 1; line_start = True; i += 1; continue
        if stack and stack[-1] in ('"', '"""'):
            q = stack[-1]
            if q == '"' and c == '\\': i += 2; continue
            if text.startswith(q, i):
                j = i + len(q)
                if q == '"""':
                    while j < n and text[j] == '"': j += 1  # a raw string ends at the last """ of a run
                stack.pop(); i = j; continue
            if text.startswith('${', i): stack.append(0); i += 2; continue
            i += 1; continue
        if text.startswith('//', i):
            j = text.find('\n', i); i = n if j < 0 else j; continue
        if text.startswith('/*', i):
            j = text.find('*/', i + 2); seg = text[i:(n if j < 0 else j + 2)]
            line += seg.count('\n'); i += len(seg); continue
        if text.startswith('"""', i): stack.append('"""'); i += 3; continue
        if c == '"': stack.append('"'); i += 1; continue
        if c == "'":
            m = re.match(r"'(\\u[0-9a-fA-F]{4}|\\.|[^\\'])'", text[i:])
            if m: i += len(m.group(0)); continue
        if line_start and not c.isspace():
            line_start = False
            if depth == 0 and paren == 0 and not stack and text.startswith('override ', i):
                problems.append(f'line {line}: override at top level (a brace closed the class early)')
        if not stack:
            if c == '(': paren += 1
            elif c == ')': paren = max(0, paren - 1)
        if c == '{':
            if stack and isinstance(stack[-1], int): stack[-1] += 1
            else: depth += 1
        elif c == '}':
            if stack and isinstance(stack[-1], int):
                if stack[-1] == 0: stack.pop()
                else: stack[-1] -= 1
            else:
                depth -= 1
                if depth < 0:
                    problems.append(f'line {line}: closing brace with nothing open'); depth = 0
        i += 1
    if depth: problems.append(f'end of file: {depth} brace(s) left open')
    return problems

def main():
    bad = 0
    files = sorted((ROOT / 'app/src').rglob('*.kt')) + sorted((ROOT / 'tools').rglob('*.kt'))
    for f in files:
        for p in scan(f.read_text(encoding='utf-8')):
            print(f'{f.relative_to(ROOT)}: {p}'); bad += 1
    print(f'braces: {len(files)} Kotlin files, {bad} problem(s)')
    return 1 if bad else 0

if __name__ == '__main__':
    sys.exit(main())
