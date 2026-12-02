# Paged comparison wire format

Submit the existing comparison request to `POST /comparisons`. The effective settings and IDs have the same shape as the full comparison. The response includes a whole-result summary and the page containing the first visible change. For example, a final body edit on the second page returns this envelope (IDs and tokens are illustrative).

```json
{
  "comparisonId": "result-id", "oldFileId": "original-id", "newFileId": "revised-id",
  "algorithm": "MYERS",
  "ignore": {"whitespace": false, "case": false, "punctuation": false, "numbering": false},
  "summary": {"modified": 1, "added": 0, "removed": 0, "moved": 0, "ignored": 0, "coarsened": 0},
  "firstChange": {"sectionId": "u1", "blockId": "u1.b100", "partIndex": 0},
  "page": {
    "position": 2, "totalPages": 2, "previousCursor": "previous-token", "nextCursor": null,
    "sections": [{
      "id": "u1", "change": "MODIFIED", "moved": false, "diffMode": "WORD",
      "originalSectionId": "s1", "originalIndex": 0, "originalLevel": 1,
      "revisedSectionId": "s1", "revisedIndex": 0, "revisedLevel": 1,
      "label": "Introduction", "continuedBefore": true, "continuedAfter": false,
      "items": [{
        "id": "u1.b100", "kind": "PARAGRAPH", "change": "MODIFIED",
        "originalParagraphId": "s1.p100", "revisedParagraphId": "s1.p100", "coarsened": false,
        "partIndex": 0, "lastPart": true,
        "segments": [
          {"index": 0, "type": "EQUAL", "text": "Return "},
          {"index": 1, "type": "REMOVED", "text": "two"},
          {"index": 2, "type": "ADDED", "text": "three"}
        ]
      }]
    }]
  }
}
```

`GET /comparisons/{comparisonId}/pages` returns the page object directly. Omit the cursor for page one or pass a returned token as the `cursor` query parameter. Positions start at one. Missing navigation cursors and an absent first change are explicit JSON nulls. A section-only anchor has `blockId: null` and `partIndex: 0`. A section with no blocks is represented by its metadata with an empty items array and counts as one item. The label is bounded display text.

Section metadata and block fields follow the full result, with absent optional source fields omitted. Heading items use `kind: "HEADING"` and body items use `"PARAGRAPH"`. Block parts start at zero. Adjacent fragments with the same segment index belong to the same original segment. Concatenate their text fields in page and part order. Suppressed fragments preserve both sides independently, for example `{"index":3,"type":"SUPPRESSED","originalText":"A","revisedText":"a","ignored":["CASE"]}`. Empty-heading level changes may have an empty segments array.

Both POST routes use the same input error contract. Page reads return `400 INVALID_PAGE_CURSOR` for a bad cursor on an owned result and `404 RESULT_UNAVAILABLE` for missing, expired or other-session handles. Creation can return `503 RESULT_CAPACITY_EXCEEDED` when the snapshot exceeds the result cache capacity.
