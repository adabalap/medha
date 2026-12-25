# Embeddings: finding things by meaning

Medha makes embeddings with **EmbeddingGemma 2** (text, 270M), run by the same
LiteRT-LM library as the chat model. Until the model is on the phone,
`/v1/embeddings` answers 501 and everything else works as before.

---

## What changed, and why the interface had to move

The old hook was:

```kotlin
Retriever(db, embedder = { text -> floatArrayOf(...) })
```

That cannot express a modern retrieval model. EmbeddingGemma is **asymmetric** —
it wants a different instruction prefix depending on which side of the search
the text is on:

| side | prefix |
|---|---|
| query | `task: search result \| query: ` |
| document | `title: <title\|none> \| text: ` |

Using the wrong prefix, or none, does not throw. It quietly costs recall. Silent
quality loss is the worst failure mode a retrieval system has, so the asymmetry
is now in the type:

```kotlin
interface Embedder {
    val id: String          // "embeddinggemma-2-text-270m@768" — the embedding SPACE
    val dimensions: Int
    suspend fun embedQuery(text: String): FloatArray?
    suspend fun embedDocument(text: String, title: String? = null): FloatArray?
}
```

The trailing space in both prefixes is part of the spec. Do not tidy it away.

---

## Retrieval is hybrid, not "vector instead of lexical"

Dense retrieval is strong on paraphrase and weak on **exact tokens**. Embeddings
of `order AX-99213` and `order AX-99871` sit almost on top of each other,
because the model encodes *"an order reference"* and not the digits.

For transactional corpora that is the common case, not an edge case: order codes,
tracking numbers, account digits, short names. So Medha runs both and fuses them
with **Reciprocal Rank Fusion**:

```
score(d) = Σ  1 / (60 + rank_in_list(d))
```

RRF reads only *ranks*, never scores. That matters because cosine similarity and
IDF live on incomparable scales, and any fixed weighting between them is a magic
number that silently stops being correct when the corpus changes.

`/rag/query` reports which mode ran: `hybrid`, `vector`, or `lexical`.

---

## Storage changes (schema v3)

| | v2 | v3 |
|---|---|---|
| vector format | comma-separated TEXT | float32 LE **BLOB** |
| size per 768-dim vector | ~9 KB + parse per query | 3 KB, no parsing |
| model provenance | none | `embeddingModel`, `embeddingDim` |

**The provenance column is the important one.** Without it, swapping embedders
or changing Matryoshka dimensions leaves old vectors that still decode fine and
still produce a similarity number — computed in the wrong space. Plausible
nonsense. Queries are now scoped with `embeddingModel = ?`, so stale vectors are
simply invisible until reindexed.

Byte format is little-endian float32, matching the AI Edge RAG SDK's SQLite
vector store, so the two are binary-compatible.

**Migration v2 → v3 drops old vectors but keeps every chunk of text.** Their
provenance was unknowable, so re-embedding is the only honest option. Nothing
you ingested is lost; run `POST /rag/reindex` to refill.

---

## Turning it on

Settings, **Meaning search**, **Download**: 165 MB from Hugging Face, once. A
download that is stopped or loses its connection carries on from where it was.
**Choose a file** takes the same file from the phone's storage.

Either way the file must be exactly the one Medha knows, by size and SHA-256
(`rag/EmbedModel.kt`). Vectors from two different models can't be compared, and
Google has re-exported models under the same name before, so the address names a
fixed revision and the fingerprint settles the rest. Anything else is refused in
words instead of being opened.

No restart. `/system` then reports `vectorSearch: true`; if the model is here but
can't be used, `vectorSearchTrouble` says why.

An app needs the `rag` permission, which paired apps have by default. Up to
v0.34.0 `/v1/embeddings` didn't ask for it, because it could only answer 501.

**Existing chunks in Medha's own collections:**

```bash
curl -X POST -H "Authorization: Bearer $TOKEN" \
     -H 'Content-Type: application/json' -d '{}' \
     http://127.0.0.1:8001/rag/reindex
# {"embedded":64,"remaining":112,"status":"more remaining","model":"..."}
```

Batched at 64 per call so a large collection never monopolises the device.
Repeat until `remaining` is 0.

---

## Long text

One text is read up to **512 tokens**. The engine refuses anything longer, so
`LiteRtEmbedder` keeps the beginning that fits, ending at a word, and tries again.
How much fits depends on the script: roughly 2,000 characters of English, and
well under half of that in Telugu.

---

## Memory and speed

It is a second model: about 330 MB while loaded, about 27 ms a text on an S26
Ultra by Google's figures (not measured here). It loads with the first request,
leaves after five minutes without one, and at once when Android asks for memory;
the next request loads it again. It runs on the CPU, where it is as fast as on
the GPU, and the GPU stays with the chat model.

---

## Endpoints

```
POST /v1/embeddings   {"input":["..."], "input_type":"query"|"document"}
POST /rag/reindex     {"collection":"optional"}
```

`input_type` is a Medha extension. OpenAI's schema has no field for retrieval
asymmetry, and defaulting silently to the query prefix would corrupt an indexing
pipeline — so the default is `document`.

---

## What is verified, and what is not

**Executed and passing (26 assertions):** prefix strings exact including
trailing spaces; L2 normalisation including the zero-vector case; cosine via dot
product; float32 LE round-trip at 768 dims; the 3072-byte size claim;
little-endian byte order; the model-identity guard excluding stale and
unembedded rows; RRF fusion — items in both lists rank first, single-sided
fusion, topK, no duplicates, and specifically that an exact-identifier chunk
survives fusion.

`tools/tests/EmbedModelTest` adds 56: the download against a server that drops
lines, ignores ranges and sends wrong bytes; long text in English and Telugu;
loading, resting, giving memory back, and a library that won't load.

**Not verified:** the model itself on a phone. `logcat -s LiteRtEmbedder` says when
it opens, how long that took, and why if it doesn't.
