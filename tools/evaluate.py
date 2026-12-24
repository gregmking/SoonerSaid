#!/usr/bin/env python3
"""Runs the cleanup prompt over tools/cases.json with the real model and says which answers are off.

    GROQ_API_KEY=... tools/evaluate.py [--model NAME] [part of a case's name ...]
    tools/evaluate.py --check

To change how dictation is cleaned up, add a case, edit cleanup.txt or examples.json in app/src/main/assets, and run
this. The examples are shown to the model, so none of them may be a case as well. An answer also has to get past the
same check as in the app (Sense.kt). It uses one request per case, or two where the app would
ask the backup model as well, and the free plan allows 10 a minute and 100 a day for each model: name some cases to run fewer.

A case has the answers that are right ("want"), or what has to be in them and what must not ("has" and "not") with an
example of a good one. "wording" says that the example's words are the right ones, all of them and no others, however
they are punctuated and laid out: most dictation is like that. "takes_back" says that the speaker takes back so much that
the app needs a second opinion.
--check asks no model: it only looks whether the cases and the check make sense themselves.
"""
import argparse, json, os, pathlib, re, sys, time, unicodedata, urllib.error, urllib.request
from collections import Counter
from functools import lru_cache

ROOT = pathlib.Path(__file__).resolve().parent.parent
ASSETS = ROOT / "app/src/main/assets"
PROMPT = (ASSETS / "cleanup.txt").read_text().strip()
EXAMPLES = json.loads((ASSETS / "examples.json").read_text())


def message(case):
    """The same message Cleaner sends."""
    parts = [(tag, case.get(tag, "")) for tag in ("words", "field", "before", "after", "transcript")]
    return "\n".join(f"<{tag}>{text}</{tag}>" for tag, text in parts if text.strip())


def ask(case, model, effort):
    body = {
        "model": model, "reasoning_effort": effort, "temperature": 0,
        "messages": [
            {"role": "system", "content": PROMPT},
            *(m for e in EXAMPLES for m in ({"role": "user", "content": message(e)}, {"role": "assistant", "content": e["typed"]})),
            {"role": "user", "content": message(case)},
        ],
    }
    request = urllib.request.Request(
        "https://api.groq.com/openai/v1/chat/completions", json.dumps(body).encode(),
        {"Authorization": f"Bearer {os.environ.get('GROQ_API_KEY', '')}", "Content-Type": "application/json", "User-Agent": "evaluate"},
    )
    started = time.time()
    with urllib.request.urlopen(request, timeout=30) as reply:
        answer = json.load(reply)
    return answer["choices"][0]["message"]["content"].strip(), answer["usage"], time.time() - started


def passes(case, text):
    text = text.replace("’", "'")
    if "want" in case and text not in case["want"]:
        return False
    if case.get("wording") and words(text) != words(case["example"]):
        return False
    unwanted = [p for p in case.get("not", []) if (re.search(rf"\b{re.escape(p)}\b", text) if p.strip() else p in text)]
    return not unwanted and all(re.search(p, text) for p in case.get("has", []))


# The rest is Sense.kt, in Python. tools/checks.json keeps the two the same.
FINE, DOUBTFUL, WRONG = "Fine", "Doubtful", "Wrong"
ONE_BY_ONE = ("CJK UNIFIED", "CJK COMPAT", "HIRAGANA", "KATAKANA", "THAI")


def words(text):
    found, word = [], ""
    for i, char in enumerate(text + " "):
        if unicodedata.category(char)[0] in "LMN":
            if unicodedata.name(char, "").startswith(ONE_BY_ONE):
                found += [word, char]
                word = ""
            else:
                word += char.lower()
        elif not (char in "'’" and word and unicodedata.category((text + " ")[i + 1])[0] in "LM"):  # an apostrophe is left out
            found.append(word)
            word = ""
    return [w for w in found if w]


def is_figure(word):
    return word[0].isdigit()


@lru_cache(None)
def alike(a, b):
    if is_figure(a) or is_figure(b):
        return a == b
    room = max(len(a), len(b)) // 3
    if not room or abs(len(a) - len(b)) > room:
        return False
    previous = list(range(len(b) + 1))
    for i, x in enumerate(a, 1):
        row = [i]
        for j, y in enumerate(b, 1):
            row.append(min(row[-1] + 1, previous[j] + 1, previous[j - 1] + (x != y)))
        previous = row
    return previous[-1] <= room


def in_order(a, b):
    best = [[0] * (len(b) + 1) for _ in range(len(a) + 1)]
    for i in reversed(range(len(a))):
        for j in reversed(range(len(b))):
            best[i][j] = best[i + 1][j + 1] + 1 if a[i] == b[j] else max(best[i + 1][j], best[i][j + 1])
    shared, i, j = [False] * len(a), 0, 0
    while i < len(a) and j < len(b):
        if a[i] == b[j]:
            shared[i] = True
            i, j = i + 1, j + 1
        elif best[i + 1][j] >= best[i][j + 1]:
            i += 1
        else:
            j += 1
    return shared


def lost(a, b):
    """Which of a's words aren't in b. What was said twice and is there once isn't lost."""
    halves = {x + y: x for x, y in zip(a, a[1:])}
    forms = {w: w if w in a else halves.get(w) or next((x for x in a if alike(w, x)), w) for w in set(b)}
    written = [forms[w] for w in b]
    pairs = set(zip(written, written[1:]))
    again = [False] + [p in pairs for p in zip(a, a[1:])] + [False]
    return [not there and not again[i] and not again[i + 1] for i, there in enumerate(in_order(a, written))]


def longest_run(gone):
    run = longest = 0
    for g in gone:
        run = run + 1 if g else 0
        longest = max(longest, run)
    return longest


def check(said, cleaned, terms=()):
    a, b = words(said), words(cleaned)
    if not b:
        return FINE if len(a) <= 3 else DOUBTFUL
    heard = set(a) | {x + y for x, y in zip(a, a[1:])}
    known = heard | {w for term in terms for w in words(term)}
    added = sum(w not in known and not is_figure(w) and not any(alike(x, w) for x in heard) for w in b)
    if added > max(1, len(b) // 10):
        return WRONG
    gone = lost(a, b)
    missing = sum(gone)
    figures = list((Counter(filter(is_figure, b)) - Counter(a)).elements())
    spelled = sum(map(len, figures)) + (sum(c in "$€£¥₹%°" for c in cleaned) if figures else 0)
    if missing == len(a) and spelled < len(a):
        return WRONG
    digits = "".join(c for w in a if is_figure(w) for c in w if c.isdigit())
    same = all(d in digits or not d.strip("0") for d in ("".join(filter(str.isdigit, w)) for w in figures))
    changed = figures and any(is_figure(w) and w not in b for w in a) and not same
    few = (missing - spelled) * 10 > len(a) * 6 or missing - spelled > 6 + len(a) // 12
    return DOUBTFUL if few or longest_run(gone) - spelled > 6 or changed else FINE


def agree(one, other):
    a, b = words(one), words(other)
    if sorted(filter(is_figure, a)) != sorted(filter(is_figure, b)):
        return False
    return not a + b or longest_run(lost(a, b)) <= 3 and longest_run(lost(b, a)) <= 3 and 4 * sum(in_order(a, b)) >= len(a) + len(b)


def terms(case):
    return [t.strip() for t in case.get("words", "").split(",") if t.strip()]


def check_lists(cases):
    wrong = []
    for c in json.loads((ROOT / "tools/checks.json").read_text()):
        verdict = check(c["said"], c["cleaned"], c.get("terms", []))
        if verdict != c["verdict"]:
            wrong.append(f"{verdict}, not {c['verdict']}: {c['said']} -> {c['cleaned']}")
    for c in cases:
        good = c.get("example") if "example" in c else c["want"][0]
        if not passes(c, good):
            wrong.append(f"{c['name']}: the example doesn't pass: {good}")
        verdict = check(c["transcript"], good, terms(c))
        if verdict != (DOUBTFUL if c.get("takes_back") else FINE):
            wrong.append(f"{c['name']}: the app finds the right answer {verdict}: {good}")
    for e in EXAMPLES:
        if check(e["transcript"], e["typed"], terms(e)) != FINE:
            wrong.append(f"The app wouldn't take this example: {e['typed']}")
        if any(c["transcript"] == e["transcript"] for c in cases):
            wrong.append(f"An example is a case too: {e['transcript']}")
    if len({c["name"] for c in cases}) < len(cases):
        wrong.append("Two cases have the same name")
    print("\n".join(wrong) or f"{len(cases)} cases make sense")
    sys.exit(bool(wrong))


def main():
    options = argparse.ArgumentParser()
    options.add_argument("--model", default="openai/gpt-oss-120b")
    options.add_argument("--backup", default="openai/gpt-oss-20b", help="asked when the app would want a second opinion")
    options.add_argument("--effort", default="low", help="how much the model thinks first; the app has it in Cleaner.kt")
    options.add_argument("--check", action="store_true", help="only look whether the cases make sense")
    options.add_argument("--pause", type=float, default=6.2, help="seconds from one request to the next")
    options.add_argument("names", nargs="*")
    options = options.parse_args()
    cases = [c for c in json.loads((ROOT / "tools/cases.json").read_text()) if not options.names or any(n in c["name"] for n in options.names)]
    if options.check:
        check_lists(cases)
    good, times = 0, []
    for case in cases:
        started = time.time()
        try:
            text, usage, took = ask(case, options.model, options.effort)
            verdict = check(case["transcript"], text, terms(case))
            if verdict == DOUBTFUL and agree(text, ask(case, options.backup, options.effort)[0]):
                verdict = "agreed"
        except urllib.error.HTTPError as e:
            print(f"FAILED  {case['name']}: HTTP {e.code} {e.read()[:200]}")
        else:
            ok = passes(case, text) and verdict in (FINE, "agreed")
            good += ok
            times.append(took)
            cached = (usage.get("prompt_tokens_details") or {}).get("cached_tokens", 0)
            print(f"{'ok ' if ok else 'OFF'} {took * 1000:5.0f} ms, {usage['prompt_tokens']} in ({cached} cached), {usage['completion_tokens']} out, {verdict}  {case['name']}")
            if not ok:
                print("      " + text.replace("\n", "\n      "))
        if case is not cases[-1]:
            time.sleep(max(0, options.pause - (time.time() - started)))
    print(f"{good} of {len(cases)}" + (f", median {sorted(times)[len(times) // 2] * 1000:.0f} ms" if times else ""))


main()
