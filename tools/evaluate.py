#!/usr/bin/env python3
"""Runs the cleanup prompt over tools/cases.json with the real model and says which answers are off.

    GROQ_API_KEY=... tools/evaluate.py [--model NAME] [part of a case's name ...]

To change how dictation is cleaned up, edit app/src/main/assets/cleanup.txt, add a case here, and run this. It uses one
request per case, and the free plan allows 10 a minute and 100 a day for each model.
"""
import argparse, json, os, pathlib, re, time, urllib.error, urllib.request

ROOT = pathlib.Path(__file__).resolve().parent.parent
PROMPT = (ROOT / "app/src/main/assets/cleanup.txt").read_text().strip()


def message(case):
    """The same message Cleaner sends."""
    parts = [(tag, case.get(tag, "")) for tag in ("words", "field", "before", "after", "transcript")]
    return "\n".join(f"<{tag}>{text}</{tag}>" for tag, text in parts if text.strip())


def ask(case, model):
    body = {
        "model": model, "reasoning_effort": "low", "temperature": 0,
        "messages": [{"role": "system", "content": PROMPT}, {"role": "user", "content": message(case)}],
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
    unwanted = [p for p in case.get("not", []) if (re.search(rf"\b{re.escape(p)}\b", text) if p.strip() else p in text)]
    return not unwanted and all(re.search(p, text) for p in case.get("has", []))


def main():
    options = argparse.ArgumentParser()
    options.add_argument("--model", default="openai/gpt-oss-120b")
    options.add_argument("--pause", type=float, default=6.2, help="seconds from one request to the next")
    options.add_argument("names", nargs="*")
    options = options.parse_args()
    cases = [c for c in json.loads((ROOT / "tools/cases.json").read_text()) if not options.names or any(n in c["name"] for n in options.names)]
    good, times = 0, []
    for case in cases:
        started = time.time()
        try:
            text, usage, took = ask(case, options.model)
        except urllib.error.HTTPError as e:
            print(f"FAILED  {case['name']}: HTTP {e.code} {e.read()[:200]}")
        else:
            ok = passes(case, text)
            good += ok
            times.append(took)
            cached = (usage.get("prompt_tokens_details") or {}).get("cached_tokens", 0)
            print(f"{'ok ' if ok else 'OFF'} {took * 1000:5.0f} ms, {usage['prompt_tokens']} in ({cached} cached), {usage['completion_tokens']} out  {case['name']}")
            if not ok:
                print("      " + text.replace("\n", "\n      "))
        if case is not cases[-1]:
            time.sleep(max(0, options.pause - (time.time() - started)))
    print(f"{good} of {len(cases)}" + (f", median {sorted(times)[len(times) // 2] * 1000:.0f} ms" if times else ""))


main()
