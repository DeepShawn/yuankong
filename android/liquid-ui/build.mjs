import { copyFile, mkdir, readFile } from "node:fs/promises";
import { resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { build } from "esbuild";

const directory = fileURLToPath(new URL(".", import.meta.url));
const output = resolve(process.argv[2] ?? "dist");
const liquidUi = resolve(directory, "node_modules/glisse");
await mkdir(output, { recursive: true });
await build({
  absWorkingDir: directory,
  entryPoints: ["src/home.jsx"],
  outdir: output,
  bundle: true,
  minify: true,
  jsx: "automatic",
  target: "chrome96",
  legalComments: "linked",
  alias: { glisse: resolve(liquidUi, "src/index.ts") },
  plugins: [{
    name: "liquidui-inline-css",
    setup(builder) {
      builder.onResolve({ filter: /\.css\?inline$/ }, args => ({
        path: resolve(args.resolveDir, args.path.slice(0, -"?inline".length)),
        namespace: "inline-css"
      }));
      builder.onLoad({ filter: /./, namespace: "inline-css" }, async args => ({
        contents: await readFile(args.path, "utf8"),
        loader: "text"
      }));
    }
  }]
});
await copyFile(resolve(directory, "src/index.html"), resolve(output, "index.html"));
await copyFile(resolve(liquidUi, "LICENSE"), resolve(output, "LiquidUI-LICENSE.txt"));
