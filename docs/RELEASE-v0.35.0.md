# Medha v0.35.0 — finding things by meaning

`/v1/embeddings` works. It had been a door with nothing behind it: the old
embedder needed a second Google library that clashed with the one Medha ships, so
nobody could switch it on. LiteRT-LM 0.21.0 has its own embedding engine, and
Medha now uses it with **EmbeddingGemma 2** (text, 270M, 100+ languages).

## For the user
Settings has a new card, **Meaning search**: Download (165 MB, once), then it is on.
No restart. Stop and Continue work, also after a lost connection. Remove takes it
away again.

## For apps
- `POST /v1/embeddings` returns 768 unit-length numbers per text, `input_type`
  `query` or `document`, up to 64 texts a call.
- It now needs the `rag` permission, as the documentation always said. Paired apps
  have it by default.
- Without the model: 501, with what to do about it. `/system` has `vectorSearch`,
  and `vectorSearchTrouble` when the model is there but can't be used.

## How it behaves
- Loads with the first request, leaves after five quiet minutes or when Android
  asks for memory, and comes back by itself. About 330 MB while loaded.
- A model that won't open never disturbs chat.
- Text over 512 tokens is embedded by its beginning.
- The file is checked by size and SHA-256 against a fixed revision, so an index
  made today still matches next year.

## Checked
`tools/tests/EmbedModelTest`, 56 checks, against a server that misbehaves and a
stand-in library. Compiled against the library's own source at v0.21.0.

**Not checked here:** the model on a phone, its speed there, and whether it finds
Telugu notes better than the model Quicksilver's agent has. That last one is what
`hg_agent compare-search` measures (Quicksilver 1.9.1). Nothing
switches over by itself.
