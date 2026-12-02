import { useEffect, useState } from "react";
import { createRoot } from "react-dom/client";
import { Button, Glass, SearchField, TabBar } from "glisse";
import "./home.css";

const tabs = [
  { value: "console", label: "命令控制台" },
  { value: "tools", label: "工具库" }
];
const shortcuts = ["远程桌面", "文件管理", "网络管理"];

function ToolCard({ tool, onOpen }) {
  function onKeyDown(event) {
    if (event.key === "Enter" || event.key === " ") {
      event.preventDefault();
      if (!event.repeat) onOpen(tool.title);
    }
  }

  return (
    <Glass className="tool-card" interactive role="button" tabIndex={0} aria-label={tool.title}
      onClick={() => onOpen(tool.title)} onKeyDown={onKeyDown}>
      <span className="tool-title">{tool.title}</span>
      <span className="tool-detail">{tool.detail}</span>
    </Glass>
  );
}

function Directory({ model, query, setQuery, send }) {
  const needle = query.trim().toLowerCase();
  const groups = model.groups ?? [];
  const open = title => send("openTool", title);
  const visible = groups.filter(group => !model.category || group.id === model.category);
  const hits = visible.flatMap(group => group.tools).filter(tool =>
    [tool.title, tool.detail, tool.keywords].some(field => field.toLowerCase().includes(needle))
  ).sort((a, b) => Number(b.title.toLowerCase().includes(needle)) - Number(a.title.toLowerCase().includes(needle)));

  return (
    <section className="directory" aria-label="查找工具">
      <div className="search-row">
        <SearchField aria-label="搜索工具" placeholder="搜索名称、功能或关键词" size="lg" maxLength={120}
          value={query} onValueChange={value => { setQuery(value); send("query", value); }} />
        <Button size="lg" onClick={() => send("fileDelay")}>文件延迟{model.fileDelay ? ` · ${model.fileDelay}` : ""}</Button>
      </div>
      <nav className="categories" aria-label="工具分类">
        {groups.map(group => (
          <Button key={group.id} size="md" variant={model.category === group.id ? "filled" : "glass"}
            aria-pressed={model.category === group.id}
            onClick={() => send("category", model.category === group.id ? "" : group.id)}>{group.title}</Button>
        ))}
      </nav>
      {needle ? (
        hits.length ? <div className="tool-grid">{hits.map(tool => <ToolCard key={tool.title} tool={tool} onOpen={open} />)}</div>
          : <p role="status" className="empty">没有找到匹配的工具</p>
      ) : (
        <>
          {!model.category && (
            <div className="shortcuts" aria-label="常用工具">
              {shortcuts.map((title, index) => (
                <Button key={title} size="lg" variant={index === 0 ? "filled" : "glass"} onClick={() => open(title)}>{title}</Button>
              ))}
            </div>
          )}
          {visible.map(group => (
            <section className="tool-group" key={group.id}>
              <h2>{group.title}</h2>
              <div className="tool-grid">
                {group.tools.map(tool => <ToolCard key={tool.title} tool={tool} onOpen={open} />)}
              </div>
            </section>
          ))}
        </>
      )}
    </section>
  );
}

function Home({ model, send }) {
  const [query, setQuery] = useState(model.query ?? "");
  useEffect(() => setQuery(model.query ?? ""), [model.searchReset]);

  return (
    <main className={model.screen === "tools" ? "workspace tools" : "workspace console"}
      data-theme={model.theme === "dark" ? "dark" : "light"} data-contrast={model.strongContrast ? "strong" : undefined}>
      <div className="backdrop" data-glisse-backdrop aria-hidden="true" />
      <div className="topbar">
        <TabBar aria-label="工作区" items={tabs} value={model.screen} onValueChange={send} />
        <div className="top-actions">
          <Button size="md" onClick={() => send("appearance")}>外观</Button>
          <Button size="md" onClick={() => send("more")}>更多</Button>
        </div>
      </div>
      <div className="connection">
        <Glass className="computer" variant="regular">
          <span className={model.connected ? "signal online" : "signal"} title={model.signal}>{model.signal}</span>
          <div className="machine">
            <div className="machine-name">{model.device}</div>
            {model.detail && <div className="machine-detail">{model.detail}</div>}
          </div>
        </Glass>
        <Button size="lg" onClick={() => send("computer")}>切换电脑</Button>
      </div>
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
