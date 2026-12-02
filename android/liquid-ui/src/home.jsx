import { useEffect, useState } from "react";
import { createRoot } from "react-dom/client";
import { Button, Glass, SearchField, SegmentedControl } from "glisse";
import "./home.css";

const tabs = [
  { value: "console", label: "控制台" },
  { value: "tools", label: "工具库" }
];
const shortcuts = ["远程桌面", "文件管理", "网络管理"];

function ToolList({ tools, open }) {
  return (
    <div className="tool-list">
      {tools.map(tool => (
        <button type="button" key={tool.title} className="tool-row" aria-label={tool.title} onClick={() => open(tool.title)}>
          <span className="item-copy"><strong>{tool.title}</strong><small>{tool.detail}</small></span>
          <span className="disclosure" aria-hidden="true">›</span>
        </button>
      ))}
    </div>
  );
}

function Directory({ model, query, setQuery, send }) {
  const needle = query.trim().toLowerCase();
  const groups = model.groups ?? [];
  const category = groups.find(group => group.id === model.category);
  const open = title => send("openTool", title);
  const candidates = category?.tools ?? groups.flatMap(group => group.tools);
  const tools = needle ? candidates.filter(tool =>
    [tool.title, tool.detail, tool.keywords].some(field => field.toLowerCase().includes(needle))
  ).sort((a, b) => Number(b.title.toLowerCase().includes(needle)) - Number(a.title.toLowerCase().includes(needle))) : candidates;

  return (
    <section className="directory" aria-label="查找工具">
      <div className="search-row">
        <SearchField aria-label="搜索工具" placeholder="搜索工具或关键词" size="lg" maxLength={120}
          value={query} onValueChange={value => { setQuery(value); send("query", value); }} />
        <Button size="lg" aria-label={model.fileDelay ? "文件延迟，当前" + model.fileDelay : "文件延迟"}
          onClick={() => send("fileDelay")}>文件延迟</Button>
      </div>
      {category || needle ? (
        <section className="results" aria-label={category?.title ?? "搜索结果"}>
          {category && (
            <div className="category-heading">
              <Button size="md" onClick={() => { setQuery(""); send("query", ""); send("category", ""); }}>‹ 返回分类</Button>
              <h2>{category.title}</h2>
            </div>
          )}
          {tools.length ? <ToolList tools={tools} open={open} /> : <p role="status" className="empty">没有找到匹配的工具</p>}
        </section>
      ) : (
        <>
          <nav className="shortcuts" aria-label="常用工具">
            {shortcuts.map(title => <button type="button" key={title} onClick={() => open(title)}>{title}</button>)}
          </nav>
          <nav className="categories" aria-label="工具分类">
            {groups.map(group => (
              <button type="button" key={group.id} className="category" aria-label={group.title}
                onClick={() => send("category", group.id)}>
                <span className="item-copy"><strong>{group.title}</strong><small>{group.examples}</small></span>
                <span className="disclosure" aria-hidden="true">›</span>
              </button>
            ))}
          </nav>
        </>
      )}
    </section>
  );
}

function Home({ model, send }) {
  const [query, setQuery] = useState(model.query ?? "");
  useEffect(() => setQuery(model.query ?? ""), [model.searchReset]);
  useEffect(() => { window.scrollTo(0, 0); }, [model.category, model.screen]);

  return (
    <main className={model.screen === "tools" ? "workspace tools" : "workspace console"}
      data-theme={model.theme === "dark" ? "dark" : "light"} data-contrast={model.strongContrast ? "strong" : undefined}>
      <div className="backdrop" data-glisse-backdrop aria-hidden="true" />
      <header className="workspace-header">
        <Glass className="header-material" variant="regular" aria-hidden="true" />
        <button type="button" className="computer" aria-label="切换电脑" onClick={() => send("computer")}>
          <span className={model.connected ? "connection-dot online" : "connection-dot"} aria-hidden="true" />
          <span className="machine">
            <span className="machine-name">{model.device}</span>
            {model.detail && <span className="machine-detail">{model.detail}</span>}
          </span>
          <span className="signal">{model.signal}</span>
          <span className="disclosure" aria-hidden="true">›</span>
        </button>
        <SegmentedControl className="workspace-switch" aria-label="工作区" items={tabs} value={model.screen} onValueChange={send} />
        <Button className="more" size="lg" onClick={() => send("more")}>更多</Button>
      </header>
      {model.screen === "tools" && <Directory model={model} query={query} setQuery={setQuery} send={send} />}
    </main>
  );
}

const root = createRoot(document.getElementById("root"));
let bridge;
function render(data) {
  const model = JSON.parse(data);
  root.render(<Home model={model} send={(action, value) => bridge.postMessage(JSON.stringify({ action, value }))} />);
}

// Android transfers the port to this packaged page's exact origin.
window.addEventListener("message", event => {
  if (bridge || event.ports.length !== 1 || (event.source && event.source !== window)) return;
  bridge = event.ports[0];
  bridge.onmessage = update => render(update.data);
  render(event.data);
  bridge.postMessage(JSON.stringify({ action: "ready" }));
});
