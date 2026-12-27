// Validate the explicitly selected persistent page from full Gradle verification.
const assert = require('node:assert/strict');
if (process.argv.length !== 3) throw new Error('Specify the exact verified pages/index.html path');
const html = require('node:fs').readFileSync(process.argv[2], 'utf8');
assert(!/titleMode|0[.]0[.]2 对照|@VERSION@/.test(html));
const labels = [];
const ctx = {
  fillRect(...a) { assert(a.every(Number.isFinite)); },
  scale(){}, drawImage(){}, fillText(s){ labels.push(s); }
};
function element() {
  return {value:'',children:[],add(){},append(b){this.children.push(b)},setAttribute(){},getContext(){return ctx}};
}
const all = {};
const get = id => all[id] ??= element();
get('modes').children = Array.from({length:4},element);
get('range').value = 72;
const run = new Function('document','Option',html.split('<script>')[1].split('</script>')[0]);
run({getElementById:get,createElement:element},class {});
const groups = get('quick').children.map(row=>row.children[1].children);
assert.deepEqual(groups.map(group=>group.length), [19,8,7]);
const choices = groups.flat();
assert.equal(new Set(choices.map(b=>b.textContent)).size,34);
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
for (const size of ['2560x1351','2560x1440','2560x1600']) {
  get('size').value=size;
  get('size').onchange();
  for (const [index, expected] of ['14×2','倒 U','镜像','原版'].entries()) {
    get('modes').children[index].onclick();
    choices.find(b=>b.textContent==='钢箱').onclick();
    assert(get('result').textContent.includes(expected));
  }
}
console.log(choices.length,'presets, four modes and title rules passed');
