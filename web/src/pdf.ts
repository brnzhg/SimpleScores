import { getDocument, GlobalWorkerOptions, type PDFDocumentLoadingTask } from "pdfjs-dist"
import workerUrl from "pdfjs-dist/build/pdf.worker.min.mjs?url"

GlobalWorkerOptions.workerSrc = workerUrl

export function openPdf(data: ArrayBuffer): PDFDocumentLoadingTask {
  const assets = new URL("pdfjs/", document.baseURI).href
  return getDocument({
    // pdf.js takes the buffer over, and callers may still need theirs.
    data: data.slice(0),
    wasmUrl: `${assets}wasm/`, cMapUrl: `${assets}cmaps/`, cMapPacked: true,
    standardFontDataUrl: `${assets}standard_fonts/`, iccUrl: `${assets}iccs/`,
  })
}

export async function countPages(data: ArrayBuffer): Promise<number> {
  const task = openPdf(data)
  try {
    return (await task.promise).numPages
  } finally {
    await task.destroy()
  }
}
