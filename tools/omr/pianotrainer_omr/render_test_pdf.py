import sys, verovio, cairosvg, pymupdf
src, out = sys.argv[1], sys.argv[2]
tk = verovio.toolkit()
tk.setOptions({"pageWidth": 2100, "pageHeight": 2970, "scale": 40, "footer": "none"})
tk.loadFile(src)
pdf = pymupdf.open()
for p in range(1, tk.getPageCount() + 1):
    pdf.insert_pdf(pymupdf.open("pdf", cairosvg.svg2pdf(bytestring=tk.renderToSVG(p).encode())))
pdf.save(out)
print(out, tk.getPageCount(), "pages")
