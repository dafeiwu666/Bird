const fs = require('node:fs');
const fsp = require('node:fs/promises');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');
const { fileURLToPath } = require('node:url');
const { Transform } = require('node:stream');
const { pipeline } = require('node:stream/promises');
const yauzl = require('yauzl');
const yazl = require('yazl');

const MAX_FILE = 2 * 1024 ** 3;
const MAX_TOTAL = 16 * 1024 ** 3;
const MAX_JSON = 32 * 1024 ** 2;
const MAX_ITEMS = 50000;
const ENTITY = /^[A-Za-z0-9:_-]{1,300}$/;
const REFERENCE = /^assets\/[a-zA-Z0-9_-]{1,120}$/;
const GROUP_COLORS = Object.freeze({
  red: '#E66161', orange: '#E99A53', yellow: '#D8B94A', green: '#69A86B',
  aqua: '#54AFA8', blue: '#6497DB', purple: '#9C7BC3', pink: '#D77DAB'
});
const types = {
  jpg: 'image/jpeg', jpeg: 'image/jpeg', png: 'image/png', webp: 'image/webp', gif: 'image/gif',
  avif: 'image/avif', heic: 'image/heic', svg: 'image/svg+xml', tif: 'image/tiff', tiff: 'image/tiff',
  bmp: 'image/bmp', ico: 'image/x-icon', mp4: 'video/mp4', mov: 'video/quicktime', webm: 'video/webm',
  mkv: 'video/x-matroska', mp3: 'audio/mpeg', m4a: 'audio/mp4', wav: 'audio/wav', flac: 'audio/flac',
  ogg: 'audio/ogg', pdf: 'application/pdf', txt: 'text/plain', url: 'text/uri-list'
};
const array = value => Array.isArray(value) ? value : [];
const string = value => typeof value === 'string' ? value : '';
const nameKey = name => string(name).trim().normalize('NFKC').toLowerCase();
const digest = value => crypto.createHash('sha256').update(value).digest('hex');
const when = value => Number.isFinite(Number(value)) && Number(value) > 0 ? Number(value) : Date.now();
const positive = value => Number.isFinite(Number(value)) ? Math.max(0, Number(value)) : 0;
const isWeb = value => /^https?:\/\/[^\s]+$/i.test(value);
const extSafe = value => /^[a-z0-9]{1,12}$/.test(value) ? value : 'bin';

async function libraryScope(api) {
  const info = await api.library.info();
  const current = string(api.library.path) || string(info.path) || string(info.libraryPath);
  if (!current) throw new Error('当前 Eagle 素材库路径不可用');
  const normalized = path.resolve(current);
  const scopePath = process.platform === 'win32' ? normalized.toLowerCase() : normalized;
  return { id: digest(scopePath).slice(0, 24), name: string(api.library.name) || string(info.name) || path.basename(current) };
}
async function currentScope(api, expected) {
  if ((await libraryScope(api)).id !== expected.id) throw new Error('当前素材库已切换，请重新操作');
}
function flatFolders(input, root = '', output = new Map()) {
  for (const folder of array(input)) {
    const id = string(folder.id);
    if (!id || output.has(id)) continue;
    output.set(id, {
      id, parent: string(folder.parent) || root, name: string(folder.name),
      description: string(folder.description), autoTags: array(folder.tags || folder.autoTags),
      color: GROUP_COLORS[folder.iconColor] || colorHex(folder.iconColor)
    });
    flatFolders(folder.children, id, output);
  }
  return output;
}
function folderTree(records) {
  if (records.length > MAX_ITEMS) throw new Error('交换包文件夹数量过多');
  const remaining = new Map();
  const children = new Map();
  for (const folder of records) {
    const id = string(folder?.id);
    const parent = string(folder?.parent);
    if (!ENTITY.test(id) || remaining.has(id) || !nameKey(folder?.name))
      throw new Error('交换包文件夹结构无效');
    remaining.set(id, folder);
    if (!children.has(parent)) children.set(parent, []);
    children.get(parent).push(id);
  }
  const order = [...(children.get('') || [])];
  for (let i = 0; i < order.length; i++) order.push(...(children.get(order[i]) || []));
  if (order.length !== remaining.size) throw new Error('交换包文件夹缺少上级或存在循环');
  return order.map(id => remaining.get(id));
}
function groupColor(color) {
  if (GROUP_COLORS[color]) return color;
  if (!/^#[0-9a-f]{6}$/i.test(color)) return '';
  const rgb = token => token.match(/[0-9a-f]{2}/gi).map(value => parseInt(value, 16));
  const actual = rgb(color);
  return Object.entries(GROUP_COLORS).sort((a, b) => {
    const distance = entry => rgb(entry[1]).reduce((sum, value, i) => sum + (value - actual[i]) ** 2, 0);
    return distance(a) - distance(b);
  })[0][0];
}
function colorHex(value) {
  if (typeof value === 'string' && /^#[0-9a-f]{6}$/i.test(value)) return value;
  if (Array.isArray(value) && value.length >= 3)
    return '#' + value.slice(0, 3).map(x => Math.max(0, Math.min(255, Math.round(Number(x) || 0))).toString(16).padStart(2, '0')).join('');
  return '';
}
function assetPath(item) {
  const filename = string(item.fileURL) || string(item.filePath);
  if (filename.startsWith('file:')) return fileURLToPath(filename);
  if (path.isAbsolute(filename)) return filename;
  throw new Error('找不到原件：' + item.name);
}
function eagleKey(scope, id) { return 'eagle:' + scope.id + ':' + id; }
function mapping(index, scope) {
  if (!Object.hasOwn(index, scope.id)) index[scope.id] = {};
  return index[scope.id];
}
async function exportPack(api, scope, items, destination, index) {
  await currentScope(api, scope);
  if (items.length > MAX_ITEMS) throw new Error('超过 50,000 项，请分批导出');
  const records = mapping(index, scope);
  const aliases = new Map(Object.entries(records).map(([key, value]) => [value.id, key]));
  const groups = api.tagGroup?.get ? await api.tagGroup.get() : [];
  const folders = Array.from(flatFolders(await api.folder.getAll()).values());
  const groupRecords = array(groups).map(group => ({
    id: string(group.id) || crypto.randomUUID(), name: string(group.name),
    tags: array(group.tags).filter(tag => typeof tag === 'string'),
    color: GROUP_COLORS[group.color] || colorHex(group.color), description: string(group.description)
  }));
  const payload = new Map();
  const entries = [];
  let total = 0;
  for (const item of items) {
    const id = string(item.id);
    if (!id || item.isDeleted) continue;
    const ext = string(item.ext).toLowerCase();
    const row = {
      id, transferKey: aliases.get(id) || eagleKey(scope, id), name: string(item.name) || '未命名',
      ext, mime: types[ext] || 'application/octet-stream', url: string(item.url), origin: 'Eagle',
      tags: array(item.tags), folders: array(item.folders), annotation: string(item.annotation),
      rating: positive(item.star), created: when(item.importedAt), modified: when(item.modifiedAt || item.modificationTime || item.lastModified),
      width: positive(item.width), height: positive(item.height), duration: positive(item.duration) * 1000,
      comments: array(item.comments), palette: array(item.palettes).map(entry => colorHex(entry.color || entry)).filter(Boolean)
    };
    if (ext !== 'url') {
      const original = assetPath(item);
      const info = await fsp.stat(original);
      if (!info.isFile() || info.size > MAX_FILE) throw new Error('原件不可用或超过 2 GB：' + row.name);
      total += info.size;
      if (total > MAX_TOTAL) throw new Error('交换包超过 16 GB，请分批导出');
      row.file = 'assets/' + entries.length;
      row.size = info.size;
      payload.set(row.file, original);
    }
    entries.push(row);
  }
  const manifest = Buffer.from(JSON.stringify({ format: 'birdpack', version: 1, source: 'eagle', library: scope.name,
    folders, tagGroups: groupRecords, items: entries }), 'utf8');
  if (manifest.length > MAX_JSON) throw new Error('交换包清单过大，请分批导出');
  await currentScope(api, scope);
  const temporary = destination + '.' + crypto.randomUUID() + '.tmp';
  const zip = new yazl.ZipFile();
  const written = pipeline(zip.outputStream, fs.createWriteStream(temporary, { flags: 'wx' }));
  zip.on('error', error => zip.outputStream.destroy(error));
  try {
    zip.addBuffer(manifest, 'manifest.json');
    for (const [label, filename] of payload) zip.addFile(filename, label, { compress: false });
    zip.end();
    await written;
    await fsp.rename(temporary, destination);
  } catch (error) {
    zip.outputStream.destroy(error);
    await written.catch(() => {});
    await fsp.rm(temporary, { force: true });
    throw error;
  }
}
function openZip(filename) {
  return new Promise((resolve, reject) => yauzl.open(filename, { lazyEntries: true, strictFileNames: true,
    validateEntrySizes: true, autoClose: false }, (error, zip) => error ? reject(error) : resolve(zip)));
}
function scan(zip) {
  const entries = new Map();
  return new Promise((resolve, reject) => {
    let total = 0;
    zip.on('error', reject);
    zip.on('end', () => resolve(entries));
    zip.on('entry', entry => {
      if (entries.size > MAX_ITEMS || entries.has(entry.fileName)
          || (entries.size === 0 && entry.fileName !== 'manifest.json')
          || (entry.fileName !== 'manifest.json' && !REFERENCE.test(entry.fileName))) {
        reject(new Error('交换包目录无效'));
        return;
      }
      const limit = entry.fileName === 'manifest.json' ? MAX_JSON : MAX_FILE;
      total += entry.uncompressedSize;
      if (entry.uncompressedSize > limit || total > MAX_TOTAL + MAX_JSON || (entry.generalPurposeBitFlag & 1)) {
        reject(new Error('交换包包含加密条目或超过大小限制'));
        return;
      }
      entries.set(entry.fileName, entry);
      zip.readEntry();
    });
    zip.readEntry();
  });
}
function stream(zip, entry) {
  return new Promise((resolve, reject) => zip.openReadStream(entry, (error, input) => error ? reject(error) : resolve(input)));
}
async function loadManifest(zip, entries) {
  const manifest = entries.get('manifest.json');
  if (!manifest) throw new Error('交换包缺少清单');
  const chunks = [];
  for await (const chunk of await stream(zip, manifest)) chunks.push(chunk);
  const pack = JSON.parse(Buffer.concat(chunks).toString('utf8'));
  if (pack.format !== 'birdpack' || pack.version !== 1 || !Array.isArray(pack.items) || pack.items.length > MAX_ITEMS)
    throw new Error('交换包版本不兼容或素材数量超限');
  const seen = new Set();
  const files = new Set();
  for (const item of pack.items) {
    if (!ENTITY.test(string(item?.transferKey)) || seen.has(item.transferKey) || !nameKey(item?.name))
      throw new Error('交换包素材标识无效或重复');
    seen.add(item.transferKey);
    if (item.file) {
      if (!REFERENCE.test(item.file) || !entries.has(item.file)) throw new Error('交换包缺少原件');
      files.add(item.file);
    }
  }
  if (entries.size !== files.size + 1) throw new Error('交换包含有清单外文件');
  return pack;
}
async function extract(zip, entry, destination, expected) {
  const hash = crypto.createHash('sha256');
  const verify = new Transform({
    transform(chunk, _encoding, callback) {
      hash.update(chunk);
      callback(null, chunk);
    }
  });
  await pipeline(await stream(zip, entry), verify, fs.createWriteStream(destination, { flags: 'wx' }));
  if (expected && hash.digest('hex') !== expected) throw new Error('原件完整性校验失败');
}
async function addFolders(api, ordered) {
  const found = new Map();
  for (const folder of flatFolders(await api.folder.getAll()).values())
    found.set(folder.parent + '\u0000' + nameKey(folder.name), folder.id);
  const mapped = new Map();
  for (const folder of ordered) {
    const parent = mapped.get(folder.parent) || '';
    const key = parent + '\u0000' + nameKey(folder.name);
    let id = found.get(key);
    if (!id) {
      const created = await api.folder.create({ name: folder.name, description: string(folder.description), ...(parent ? { parent } : {}) });
      id = string(created?.id);
      if (!id) throw new Error('Eagle 无法创建文件夹：' + folder.name);
      const color = groupColor(string(folder.color));
      if (color && typeof created.save === 'function') {
        created.iconColor = color;
        await created.save();
      }
      found.set(key, id);
    }
    mapped.set(folder.id, id);
  }
  return mapped;
}
async function addGroups(api, groups, report) {
  if (!groups.length) return;
  if (!api.tagGroup?.get || !api.tagGroup?.create) { report.errors.push('此 Eagle 版本无法导入标签组。'); return; }
  const known = new Map(array(await api.tagGroup.get()).map(group => [nameKey(group.name), group]));
  for (const group of groups) {
    if (!nameKey(group?.name)) continue;
    const tags = [...new Set(array(group.tags).filter(text => typeof text === 'string' && text.trim()))];
    try {
      const groupKey = nameKey(group.name);
      const existing = known.get(groupKey);
      if (!existing) {
        const created = await api.tagGroup.create({ name: group.name, tags, color: groupColor(string(group.color)),
          description: string(group.description) });
        if (created) known.set(groupKey, created);
      } else {
        const missing = tags.filter(tag => !array(existing.tags).includes(tag));
        if (missing.length && existing.addTags) await existing.addTags({ tags: missing, removeFromSource: false });
        else if (missing.length && existing.save) { existing.tags = [...array(existing.tags), ...missing]; await existing.save(); }
      }
    } catch (error) { report.errors.push('标签组 ' + group.name + '：' + error.message); }
  }
}
function itemOptions(input, folders) {
  return {
    name: input.name, annotation: string(input.annotation), website: isWeb(input.url) ? input.url : '',
    tags: array(input.tags).filter(tag => typeof tag === 'string' && tag.trim()),
    folders: [...new Set(array(input.folders).map(id => folders.get(id)).filter(Boolean))]
  };
}
function hasId(api, id) {
  return api.item.getById(id).then(item => Boolean(item), () => false);
}
async function finishItem(api, id, input, report) {
  const item = await api.item.getById(id);
  if (!item) throw new Error('无法读取刚加入的 Eagle 素材');
  item.star = Math.min(5, Math.round(positive(input.rating)));
  if (positive(input.created) && 'importedAt' in item) item.importedAt = input.created;
  if (typeof item.save === 'function') await item.save();
  if (!array(input.comments).length) return;
  if (typeof item.addComment !== 'function') { report.errors.push(input.name + '：当前 Eagle 版本无法导入批注。'); return; }
  for (const comment of input.comments) {
    const caption = { annotation: string(comment.annotation) };
    for (const field of ['x', 'y', 'width', 'height', 'duration'])
      if (Number.isFinite(comment[field])) caption[field] = comment[field];
    try { await item.addComment(caption); }
    catch (error) { report.errors.push(input.name + ' 的批注：' + error.message); }
  }
}
async function importPack(api, scope, filename, index, saveIndex, progress = () => {}) {
  const temporary = await fsp.mkdtemp(path.join(os.tmpdir(), 'bird-eagle-'));
  let zip;
  try {
    zip = await openZip(filename);
    const entries = await scan(zip);
    const pack = await loadManifest(zip, entries);
    const ordered = folderTree(array(pack.folders));
    await currentScope(api, scope);
    const folders = await addFolders(api, ordered);
    const report = { added: 0, skipped: 0, errors: [] };
    await addGroups(api, array(pack.tagGroups), report);
    if (array(pack.smartFolders).length || array(pack.actions).length)
      report.errors.push('Bird 的智能文件夹和动作规则可在 Bird 中恢复。');
    const records = mapping(index, scope);
    for (let i = 0; i < pack.items.length; i++) {
      const input = pack.items[i];
      progress(i + 1, pack.items.length);
      await currentScope(api, scope);
      const prior = Object.hasOwn(records, input.transferKey) ? records[input.transferKey] : null;
      const selfPrefix = 'eagle:' + scope.id + ':';
      const selfId = input.transferKey.startsWith(selfPrefix) ? input.transferKey.slice(selfPrefix.length) : '';
      if ((prior?.id && await hasId(api, prior.id)) || (selfId && await hasId(api, selfId))) { report.skipped++; continue; }
      let local;
      try {
        let id;
        const options = itemOptions(input, folders);
        if (input.file) {
          local = path.join(temporary, 'asset-' + i + '.' + extSafe(string(input.ext)));
          await extract(zip, entries.get(input.file), local, string(input.sha256));
          await currentScope(api, scope);
          id = await api.item.addFromPath(local, options);
        } else if (isWeb(input.url)) {
          id = await api.item.addBookmark(input.url, options);
        } else {
          local = path.join(temporary, 'note-' + i + '.txt');
          await fsp.writeFile(local, string(input.annotation), 'utf8');
          id = await api.item.addFromPath(local, options);
        }
        if (!string(id)) throw new Error('Eagle 未返回素材标识');
        records[input.transferKey] = { id };
        report.added++;
        await saveIndex();
        await finishItem(api, id, input, report);
      } catch (error) { report.errors.push(input.name + '：' + error.message); }
      finally { if (local) await fsp.rm(local, { force: true }); }
    }
    return report;
  } finally {
    if (zip) zip.close();
    await fsp.rm(temporary, { recursive: true, force: true });
  }
}

module.exports = { exportPack, importPack, libraryScope };
