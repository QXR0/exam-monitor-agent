CREATE TABLE IF NOT EXISTS notice (
    id           INTEGER PRIMARY KEY,
    module_name  TEXT,
    url          TEXT NOT NULL,
    title        TEXT NOT NULL,
    published_at TEXT,
    website      TEXT NOT NULL,
    UNIQUE (website, url)
);

-- 同一网站的多个采集入口可以收录同一条公告，各自保留首次取得的非空栏目名。
CREATE TABLE IF NOT EXISTS notice_entry (
    notice_id   INTEGER NOT NULL REFERENCES notice(id),
    entry_url   TEXT NOT NULL,
    module_name TEXT,
    PRIMARY KEY (notice_id, entry_url)
);

-- 每个由用户确认的入口保存一份配方集合，重启后继续按原网址采集。
CREATE TABLE IF NOT EXISTS notice_source (
    entry_url    TEXT PRIMARY KEY NOT NULL,
    recipes_json TEXT NOT NULL
);
