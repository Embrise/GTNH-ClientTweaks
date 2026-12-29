// Validate the explicitly selected persistent page from full Gradle verification.
const assert = require('node:assert/strict');
if (process.argv.length !== 3) throw new Error('Specify the exact verified pages/index.html path');
const html = require('node:fs').readFileSync(process.argv[2], 'utf8');
assert(!/titleMode|0[.]0[.]2 对照|@VERSION@/.test(html));
const labels = [], colors = new Set(), scrollEvents=[];
const ctx = {
  fillRect(...a) { assert(a.every(Number.isFinite)); colors.add(this.fillStyle); },
  scale(){}, drawImage(){}, fillText(s){ labels.push(s); }
};
function element(id) {
  return {id,value:'',children:[],add(){},append(...b){this.children.push(...b)},set innerHTML(value){this.children=[]},scrollIntoView(options){scrollEvents.push({id,...options})},setAttribute(){},getContext(){return ctx}};
}
const all = {},attrs={},props={};
const root={setAttribute(name,value){attrs[name]=value},style:{setProperty(name,value){props[name]=value}}};
const get = id => all[id] ??= element(id);
get('modes').children = Array.from({length:4},element);
get('range').value = 200;
// Track logical slot rectangles independently of colors or pixel rounding.
const slots = [];
const code=html.split('<script>')[1].split('</script>')[0];
const run = new Function('document','Option','slots','requestAnimationFrame','matchMedia','window',code.replace('function slot(a,b,d,e){','function slot(a,b,d,e){slots.push([a,b,d,e]);'));
run({getElementById:get,createElement:element,documentElement:root},class {constructor(text,value){this.textContent=text;this.value=value}},slots,callback=>callback(),()=>({matches:true}),{scrollTo(options){scrollEvents.push({id:'window',...options})}});
function assertSlotCount(storage) {
  const ordinary=slots.filter(([, ,w,h])=>w===18&&h===18);
  assert.equal(ordinary.length,storage+45); // Storage, 3×3 crafting, 27 inventory, 9 hotbar.
  assert.equal(new Set(ordinary.map(r=>r.join(','))).size,ordinary.length);
  assert.equal(slots.filter(([, ,w,h])=>w===26&&h===26).length,1); // Output.
}
assertSlotCount(200);
assert.equal(attrs['data-theme'],'dark');
const darkCanvas=props['--canvas'];
assert(colors.has(darkCanvas));
colors.clear();slots.length=0;
get('themeToggle').onclick();
assert.equal(attrs['data-theme'],'light');
const lightCanvas=props['--canvas'];
assert.notEqual(lightCanvas,darkCanvas);
assert(colors.has(lightCanvas) && !colors.has(darkCanvas));
assertSlotCount(200);
assert.equal(get('gallery').children.length,0);
get('themeToggle').onclick();
assert.equal(attrs['data-theme'],'dark');
assert(get('selection').textContent.includes('200'));
assert(get('result').textContent.includes('倒 U'));
assert.equal(get('gallery').children.length,0);
const groups = get('quick').children.map(row=>row.children[1].children);
assert.deepEqual(groups.map(group=>group.length), [19,8,7]);
const choices = groups.flat();
assert.equal(new Set(choices.map(b=>b.textContent)).size,34);
const selectGroups=get('preset').children;
assert.deepEqual(selectGroups.map(group=>group.children.length),[19,8,7]);
assert.deepEqual(selectGroups.flatMap(group=>group.children.map(option=>option.value)),choices.map(b=>b.textContent));
get('preset').value='木箱';
slots.length=0;
get('preset').onchange();
assertSlotCount(27);
slots.length=0;
get('themeToggle').onclick();
assertSlotCount(27);
get('themeToggle').onclick();
assert.equal(+get('range').value,27);
assert.equal(get('count').value,27);
assert(get('selection').textContent.includes('木箱'));
choices.find(b=>b.textContent==='钢箱').onclick();
assert.equal(get('preset').value,'钢箱');
get('range').value=123;
get('range').oninput();
assert.equal(get('preset').value,'');
for(const theme of ['dark','light']) {
  if(attrs['data-theme']!==theme)get('themeToggle').onclick();
  for(const mode of get('modes').children) {
    mode.onclick();
    for(const b of choices) {
      labels.length = 0;
      b.onclick();
      assert(get('result').textContent);
      if(b.textContent==='金箱') assert(labels.includes('Gold Chest'));
      if(b.textContent==='200 格') assert.equal(labels[0],'合成站');
    }
  }
}
get('themeToggle').onclick();
assert.equal(attrs['data-theme'],'dark');
for (const size of ['2560x1351','2560x1440','2560x1600']) {
  get('size').value=size;
  get('size').onchange();
  for (const [index, expected] of ['14×2','倒 U','镜像','原版'].entries()) {
    get('modes').children[index].onclick();
    choices.find(b=>b.textContent==='钢箱').onclick();
    assert(get('result').textContent.includes(expected));
  }
}
get('size').value='2560x1440';
get('size').onchange();
for (const scale of ['4','7','9']) {
  get('scale').value=scale;
  get('scale').onchange();
  for (const count of ['200 格','木箱']) {
    choices.find(b=>b.textContent===count).onclick();
    for (const i of [0,3]) {
      get('modes').children[i].onclick();
      assert.equal(get('screen').width,2560);
      assert.equal(get('screen').height,1440);
      assert(get('result').textContent.includes('形'));
      if (scale==='7' && count==='200 格') {
        assert.equal(get('left').textContent,i===0?'左侧书签　7 列':'左侧书签　5 列');
        assert.equal(get('right').textContent,i===0?'右侧物品　8 列':'右侧物品　15 列');
      }
    }
  }
}
get('scale').value='7';
get('scale').onchange();
get('modes').children[0].onclick();
get('galleryBox').open=true;
get('galleryBox').ontoggle();
assert.deepEqual(scrollEvents,[{id:'galleryBox',block:'start',behavior:'auto'}]);
const galleryNames=['木箱 · 27 格','铜箱 · 45 格','铁箱 · 54 格','钢箱 · 72 格','金箱 · 81 格','钻石箱 · 108 格','暗钢箱 · 135 格','200 格','400 格'];
assert.deepEqual(get('gallery').children.map(tile=>tile.children[0]),galleryNames);
assert(!/id="batch"|id="prev"|id="next"/.test(html));
assert(get('gallery').children[3].children[2].textContent.includes('钢箱 L 形'));
assert(get('gallery').children[7].children[2].textContent.includes('倒 U 形 · 全部可见'));
assert(get('gallery').children[8].children[2].textContent.includes('可滚动'));
const oldTile=get('gallery').children[0], selected=get('selection').textContent;
colors.clear();
get('themeToggle').onclick();
assert.equal(attrs['data-theme'],'light');
assert(colors.has(lightCanvas) && !colors.has(darkCanvas));
assert.deepEqual(get('gallery').children.map(tile=>tile.children[0]),galleryNames);
assert.notEqual(get('gallery').children[0],oldTile);
assert.equal(get('selection').textContent,selected);
assert.equal(scrollEvents.length,1); // Theme changes do not navigate.
const lightTile=get('gallery').children[0];
get('galleryBox').open=false;
get('galleryBox').ontoggle();
assert.deepEqual(scrollEvents.at(-1),{id:'window',top:0,behavior:'auto'});
get('themeToggle').onclick();
assert.equal(get('gallery').children[0],lightTile); // Hidden gallery regenerates when opened.
get('galleryBox').open=true;
get('galleryBox').ontoggle();
assert.deepEqual(scrollEvents.at(-1),{id:'galleryBox',block:'start',behavior:'auto'});
assert.equal(scrollEvents.length,3);
assert.notEqual(get('gallery').children[0],lightTile);
assert.equal(attrs['data-theme'],'dark');
// Clicking a named sample must retain its exact container, not another with the same capacity.
labels.length=0;
get('gallery').children[2].onclick();
assert.equal(get('preset').value,'铁箱');
assert.deepEqual(scrollEvents.at(-1),{id:'previewPanel',block:'start'});
assert.equal(+get('range').value,54);
assert(labels.includes('Iron Chest'));
get('gallery').children[8].onclick();
assert.equal(+get('range').value,400);
assert.equal(get('preset').value,'400 格');
assert.equal(get('pageBox').hidden,false);
console.log(choices.length,'presets, four modes, title rules and theme regression passed');
