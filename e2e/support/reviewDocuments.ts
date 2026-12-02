// Deterministic Markdown inputs shared by the benchmark and packaged reassembly check.
export const shapes = ['sparse', 'dense', 'headings', 'paragraph']

export function reviewDocument(shape: string, revised: boolean) {
  const body: string[] = []
  const count = shape === 'headings' ? 48 : shape === 'paragraph' ? 1 : 1024
  for (let i = 0; i < count; i++) {
    if (i === 0 || shape === 'headings') body.push('# Chapter ' + i)
    const changed = revised && (shape === 'dense' || i === count - 1)
    const stem = 'drafted specification'
    const repeats = shape === 'headings' ? 2 : shape === 'paragraph' ? 16000 : 228
    body.push('Paragraph ' + i + ' ' + (stem + ' ').repeat(repeats) + (changed ? 'updated' : 'initial'))
  }
  return Buffer.from(body.join('\n\n'))
}
