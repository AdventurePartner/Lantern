// 界面脚本示例，配合 screens/script_demo.yml.example 使用。
// 脚本随界面下发到玩家客户端执行：进服和 /lantern reload 时都会重新执行一遍。
// 写法见文档「界面脚本」。

// —— 选项卡：display: none 的页面不占位置 ——
var pages = { counter: ui.find('page-counter'), list: ui.find('page-list') };

function showTab(name) {
  for (var key in pages) {
    pages[key].display = key === name ? 'flex' : 'none';
  }
}

ui.find('tab-counter').on('click', () => showTab('counter'));
ui.find('tab-list').on('click', () => showTab('list'));

// —— 计数 ——
let count = 0;
const countText = ui.find('count');

ui.find('plus').on('click', (e) => {
  count++;
  countText.text = `点了 ${count} 次`;
  e.consume();
});

// —— 界面打开期间每 tick 刷新血量 ——
const hp = ui.find('hp');

ui.on('tick', () => {
  hp.text = `§7血量 ${Math.round(player.health)} / ${Math.round(player.maxHealth)}`;
});

// —— 动态列表：ui.create 的写法与 YAML 节点相同 ——
const items = ui.find('items');
const input = ui.find('new-item');

function addItem(text) {
  if (!text) return;
  const row = ui.create({
    type: 'div',
    style: { display: 'flex', 'flex-direction': 'row', 'align-items': 'center', gap: 4 },
    children: [
      { type: 'text', text: '· ' + text, style: { 'flex-grow': 1 } },
      { type: 'button', text: '删除', style: { width: 30, height: 12 } }
    ]
  });
  row.children[1].on('click', () => row.remove());
  items.append(row);
  input.value = '';
}

ui.find('add').on('click', () => addItem(input.value));
input.on('submit', (value) => addItem(value));

// —— 与服务端通信：服务端监听 LanternUiScriptEvent，或用 /lantern uisend 回复 ——
ui.find('ping').on('click', () => {
  server.send('ping', { count: count });
});

server.on('pong', (data) => {
  ui.find('reply').text = '§a服务端回复: ' + (data?.message ?? '(空)');
});

// —— 界面 placeholders 里声明的变量 ——
ui.on('placeholders', () => {
  ui.find('title').text = '§l脚本示例 §7- ' + ui.placeholder('%player_name%');
});

ui.on('open', () => console.log('script_demo 打开了'));
