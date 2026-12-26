"""Validate local references, feature specs, UML assets, and isolation in docs."""

from dataclasses import dataclass
from functools import cache
from pathlib import Path
import re
import sys
from urllib.parse import unquote, urlsplit
from xml.etree import ElementTree

ROOT = Path(__file__).resolve().parents[1]

LINK = re.compile(r"\[([^\]\n]*)\]\(([^)\s]+)\)")
HEADING = re.compile(r"^(#{1,6})\s+(.+?)\s*$")
FENCE = re.compile(r"^\s*(`{3,}|~{3,})")
LINE_RANGE = re.compile(r"L(\d+)(?:-L?(\d+))?")

UC_ID_TOKEN = r"UC-(?:[A-Z][A-Z0-9]*-)+\d{2,}"
TEST_ID_TOKEN = r"(?!UC-)(?:[A-Z][A-Z0-9]*-){2,}\d{2,}"

UC_ID = re.compile(rf"\b{UC_ID_TOKEN}\b")
TEST_ID = re.compile(rf"\b{TEST_ID_TOKEN}\b")
UC_HEADING = re.compile(rf"^(#{{2,6}})\s+(?:<a\s+[^>]*></a>\s*)?({UC_ID_TOKEN})\b")
TEST_HEADING = re.compile(
    rf"^(#{{3,6}})\s+(?:<a\s+[^>]*></a>\s*)?(?:\*\*|`)?(?P<id>{TEST_ID_TOKEN})(?:\*\*|`)?\b"
)
TEST_BULLET = re.compile(
    rf"^(?P<indent>\s*)[-*]\s+(?:<a\s+[^>]*></a>\s*)?(?:\*\*|`)?(?P<id>{TEST_ID_TOKEN})(?:\*\*|`)?(?:\s|[.·:—–-]|$)"
)
TEST_TABLE_ROW = re.compile(
    rf"^\|\s*(?:<a\s+[^>]*></a>\s*)?(?:\*\*|`)?(?P<id>{TEST_ID_TOKEN})(?:\*\*|`)?\s*\|"
)

UC_ANCHOR = re.compile(r"^(uc-(?:[a-z][a-z0-9]*-)+\d{2,})(?:-|$)", re.I)
TEST_ANCHOR = re.compile(r"^((?!uc-)(?:[a-z][a-z0-9]*-){2,}\d{2,})(?:-|$)", re.I)

MANUAL_STATUS = re.compile(
    r"\b(?:thủ công|nghiệm thu|chờ tự động(?: hóa)?|chưa tự động(?: hóa)?|"
    r"chưa thực hiện|manual|pending automation|awaiting automation)\b",
    re.I,
)

LEGACY_PV_ID = re.compile(r"\b(?:UC-PV(?:-[A-Z0-9]+)*|PV-(?:[A-Z][A-Z0-9]*-)*\d{2,})\b")
LEGACY_PV_ANCHOR = re.compile(r"^(?:uc-pv(?:-|$)|pv-(?:[a-z][a-z0-9]*-)*\d{2,}(?:-|$))", re.I)
LEGACY_PV_CLASS = re.compile(r"\bProductVideoInput\b")
LEGACY_PV_TEXT_PATH = re.compile(r"\bfeatures[/\\]product-video\b", re.I)
PRIVATE_DOCS_TOKEN = re.compile(r"\bprivate_docs\b", re.I)

REQUIRED_UML_TYPES = ("use-case", "activity", "sequence")


def _field_pattern(label):
    return re.compile(
        rf"^(?:\s*(?:[-*]\s+)?\*\*|\s*\|\s*(?:\*\*)?|#{{3,6}}\s+)\s*{label}\b",
        re.I,
    )


REQUIRED_UC_FIELDS = (
    ("Tác nhân", _field_pattern("Tác nhân")),
    ("Điều kiện trước", _field_pattern("Điều kiện trước")),
    ("Luồng chính", _field_pattern("Luồng chính")),
    ("Luồng thay thế", _field_pattern("Luồng thay thế")),
    ("Ngoại lệ", _field_pattern("Ngoại lệ")),
    ("Kết quả", _field_pattern("Kết quả")),
)


@dataclass(frozen=True)
class MarkdownLink:
    line: int
    label: str
    raw: str
    path: str
    anchor: str
    target: Path


@dataclass(frozen=True)
class UcSection:
    uc_id: str
    line: int
    lines: tuple[tuple[int, str], ...]


@dataclass(frozen=True)
class TestCase:
    case_id: str
    line: int
    lines: tuple[tuple[int, str], ...]
    enclosing_ucs: tuple[str, ...]
    section_is_manual: bool


@cache
def contents(path):
    return path.read_text(encoding="utf-8")


def iter_unmasked_lines(text):
    fence_char = ""
    fence_len = 0
    for number, line in enumerate(text.splitlines(), 1):
        match = FENCE.match(line)
        if match:
            marker = match.group(1)
            if not fence_char:
                fence_char = marker[0]
                fence_len = len(marker)
                continue
            if marker[0] == fence_char and len(marker) >= fence_len and not line[match.end():].strip():
                fence_char = ""
                fence_len = 0
                continue
        if not fence_char:
            yield number, line


@cache
def anchors(path):
    unmasked = list(iter_unmasked_lines(contents(path)))
    result = {
        anchor
        for _, line in unmasked
        for anchor in re.findall(r'(?:id|name)="([^"]+)"', line)
    }
    for _, line in unmasked:
        match = HEADING.match(line)
        if not match:
            continue
        slug = re.sub(r"[^\w -]", "", match.group(2).lower().strip()).replace(" ", "-")
        unique = slug
        index = 0
        while unique in result:
            index += 1
            unique = f"{slug}-{index}"
        result.add(unique)
    return result


def extract_links(page, lines):
    result = []
    for number, line in lines:
        for label, raw in LINK.findall(line):
            url = urlsplit(raw)
            if url.scheme or url.netloc:
                continue
            decoded_path = unquote(url.path)
            target = (page.parent / decoded_path).resolve() if decoded_path else page.resolve()
            anchor = unquote(url.fragment)
            result.append(MarkdownLink(number, label, raw, decoded_path, anchor, target))
    return result


def classify_uml_type(stem):
    name = stem.lower()
    for kind in ("use-case", "activity", "sequence", "class"):
        if name == kind or name.startswith(f"{kind}-") or name.endswith(f"-{kind}"):
            return kind
    return None


def is_private_docs_ref(root, decoded_path, target):
    if any(part.lower() == "private_docs" for part in Path(decoded_path).parts):
        return True
    if target.is_relative_to(root):
        return any(part.lower() == "private_docs" for part in target.relative_to(root).parts)
    return False


def has_legacy_pv_path(decoded_path):
    return any(part.lower() == "product-video" for part in Path(decoded_path).parts)


def parse_readme(page):
    unmasked = list(iter_unmasked_lines(contents(page)))
    has_h1 = False
    sections = []
    current_id = None
    current_line = 0
    current_level = 0
    current_lines = []

    for number, line in unmasked:
        heading = HEADING.match(line)
        if heading:
            level = len(heading.group(1))
            if level == 1:
                has_h1 = True
            if current_id is not None and level <= current_level:
                sections.append(UcSection(current_id, current_line, tuple(current_lines)))
                current_id = None
                current_lines = []
            uc_match = UC_HEADING.match(line)
            if uc_match:
                current_id = uc_match.group(2)
                current_line = number
                current_level = len(uc_match.group(1))
                current_lines = []
                continue
        if current_id is not None:
            current_lines.append((number, line))

    if current_id is not None:
        sections.append(UcSection(current_id, current_line, tuple(current_lines)))

    return has_h1, sections


def _build_test_case(active):
    return TestCase(
        active["id"],
        active["line"],
        tuple(active["lines"]),
        active["enclosing_ucs"],
        active["manual"],
    )


def _start_test_case(mode, case_id, number, line, enclosing_ucs, manual, level=0, indent=0):
    return {
        "mode": mode,
        "level": level,
        "indent": indent,
        "id": case_id,
        "line": number,
        "lines": [(number, line)],
        "enclosing_ucs": enclosing_ucs,
        "manual": manual,
    }


def _handle_testing_heading(state, number, line, heading):
    level = len(heading.group(1))
    title = heading.group(2)
    if level == 1:
        state["has_h1"] = True
    active = state["active"]
    if active is not None and (active["mode"] == "bullet" or level <= active["level"]):
        state["cases"].append(_build_test_case(active))
        state["active"] = None
    if level == 2:
        state["h2_manual"] = bool(MANUAL_STATUS.search(title))
        state["h2_ucs"] = tuple(UC_ID.findall(title))
        state["sub_manual"] = False
        state["sub_ucs"] = ()
        return
    test_heading = TEST_HEADING.match(line)
    if test_heading:
        state["active"] = _start_test_case(
            "heading",
            test_heading.group("id"),
            number,
            line,
            state["sub_ucs"] or state["h2_ucs"],
            state["h2_manual"] or state["sub_manual"],
            level=level,
        )
        return
    if state["active"] is not None:
        state["active"]["lines"].append((number, line))
    elif level >= 3:
        state["sub_manual"] = bool(MANUAL_STATUS.search(title))
        state["sub_ucs"] = tuple(UC_ID.findall(title))


def _continue_active_case(state, number, line):
    active = state["active"]
    if active is None:
        return False
    if active["mode"] == "heading":
        active["lines"].append((number, line))
        return True
    stripped = line.lstrip()
    indent = len(line) - len(stripped)
    if not stripped or (indent > active["indent"] and not stripped.startswith("|")):
        active["lines"].append((number, line))
        return True
    state["cases"].append(_build_test_case(active))
    state["active"] = None
    return False


def parse_testing(page):
    state = {
        "has_h1": False,
        "cases": [],
        "h2_manual": False,
        "h2_ucs": (),
        "sub_manual": False,
        "sub_ucs": (),
        "active": None,
    }

    for number, line in iter_unmasked_lines(contents(page)):
        heading = HEADING.match(line)
        if heading:
            _handle_testing_heading(state, number, line, heading)
            continue
        if _continue_active_case(state, number, line):
            continue
        enclosing_ucs = state["sub_ucs"] or state["h2_ucs"]
        manual = state["h2_manual"] or state["sub_manual"]
        bullet = TEST_BULLET.match(line)
        if bullet:
            state["active"] = _start_test_case(
                "bullet",
                bullet.group("id"),
                number,
                line,
                enclosing_ucs,
                manual,
                indent=len(bullet.group("indent")),
            )
            continue
        table_row = TEST_TABLE_ROW.match(line)
        if table_row:
            state["cases"].append(
                TestCase(table_row.group("id"), number, ((number, line),), enclosing_ucs, manual)
            )

    if state["active"] is not None:
        state["cases"].append(_build_test_case(state["active"]))
    return state["has_h1"], state["cases"]


def validate_svg(root, image):
    rel = image.relative_to(root).as_posix()
    try:
        svg = ElementTree.parse(image).getroot()
        if svg.tag.rsplit("}", 1)[-1] != "svg" or "Syntax Error?" in contents(image):
            yield f"{rel} (invalid SVG)"
    except ElementTree.ParseError as error:
        yield f"{rel} (invalid SVG: {error})"


def check_puml_text(root, source):
    text = contents(source)
    rel = source.relative_to(root).as_posix()
    if "@startuml" not in text or "@enduml" not in text:
        yield f"{rel} (invalid PlantUML source)"
    for number, line in enumerate(text.splitlines(), 1):
        if PRIVATE_DOCS_TOKEN.search(line):
            yield f"{rel}:{number}: private_docs (private_docs dependency)"
        for match in LEGACY_PV_ID.finditer(line):
            yield f"{rel}:{number}: {match.group(0)} (legacy PV identifier)"
        if LEGACY_PV_CLASS.search(line):
            yield f"{rel}:{number}: ProductVideoInput (legacy PV class name; use AdVideoInput)"
        if LEGACY_PV_TEXT_PATH.search(line):
            yield f"{rel}:{number}: product-video (legacy PV path)"


def check_markdown_links(root, page, links, declared_ucs, declared_tests):
    rel_page = page.relative_to(root).as_posix()

    for link in links:
        location = f"{rel_page}:{link.line}: {link.raw}"
        if is_private_docs_ref(root, link.path, link.target):
            yield f"{location} (private_docs dependency)"
            continue
        if has_legacy_pv_path(link.path):
            yield f"{location} (legacy PV path)"
        if link.anchor and LEGACY_PV_ANCHOR.match(link.anchor):
            yield f"{location} (legacy PV anchor)"
        if not link.target.is_relative_to(root) or not link.target.exists():
            yield f"{location} (missing target)"
            continue
        if link.anchor and link.target.is_file():
            lines = LINE_RANGE.fullmatch(link.anchor)
            if lines:
                start, end = lines.groups()
                if not 1 <= int(start) <= int(end or start) <= len(contents(link.target).splitlines()):
                    yield f"{location} (invalid line range)"
            elif link.target.suffix == ".md" and link.anchor not in anchors(link.target):
                yield f"{location} (missing anchor)"
        yield from check_link_id_refs(location, link, declared_ucs, declared_tests)


def check_link_id_refs(location, link, declared_ucs, declared_tests):
    if link.target in declared_ucs:
        label_ucs = UC_ID.findall(link.label)
        for uc_id in label_ucs:
            if uc_id not in declared_ucs[link.target]:
                yield f"{location} (unknown UC reference: {uc_id})"
        if len(label_ucs) == 1 and link.anchor:
            anchor_match = UC_ANCHOR.match(link.anchor)
            if anchor_match and anchor_match.group(1).upper() != label_ucs[0]:
                yield f"{location} (mismatched UC anchor: {label_ucs[0]})"

    if link.target in declared_tests:
        label_cases = TEST_ID.findall(link.label)
        for case_id in label_cases:
            if case_id not in declared_tests[link.target]:
                yield f"{location} (unknown test case reference: {case_id})"
        if len(label_cases) == 1 and link.anchor:
            anchor_match = TEST_ANCHOR.match(link.anchor)
            if anchor_match and anchor_match.group(1).upper() != label_cases[0]:
                yield f"{location} (mismatched test case anchor: {label_cases[0]})"


def _strip_matching_links(line, predicate):
    def replace(match):
        url = urlsplit(match.group(2))
        if url.scheme or url.netloc:
            return match.group(0)
        if predicate(unquote(url.path)):
            return ""
        return f"[{match.group(1)}]"

    return LINK.sub(replace, line)


def _has_private_docs_part(decoded_path):
    return any(part.lower() == "private_docs" for part in Path(decoded_path).parts)


def check_markdown_text(root, page, unmasked_numbers):
    rel = page.relative_to(root).as_posix()
    for number, line in enumerate(contents(page).splitlines(), 1):
        if number in unmasked_numbers:
            private_scan = _strip_matching_links(line, _has_private_docs_part)
            pv_path_scan = _strip_matching_links(line, has_legacy_pv_path)
            id_scan = LINK.sub(r"[\1]", line)
        else:
            private_scan = line
            pv_path_scan = line
            id_scan = line
        if PRIVATE_DOCS_TOKEN.search(private_scan):
            yield f"{rel}:{number}: private_docs (private_docs dependency)"
        if LEGACY_PV_TEXT_PATH.search(pv_path_scan):
            yield f"{rel}:{number}: product-video (legacy PV path)"
        for match in LEGACY_PV_ID.finditer(id_scan):
            yield f"{rel}:{number}: {match.group(0)} (legacy PV identifier)"
        if LEGACY_PV_CLASS.search(id_scan):
            yield f"{rel}:{number}: ProductVideoInput (legacy PV class name; use AdVideoInput)"


def check_feature_readme(root, feature, readme, has_h1, sections, refs, docs):
    rel = readme.relative_to(root).as_posix()
    index_refs = refs.get((docs / "README.md").resolve(), set())
    if readme.resolve() not in index_refs:
        yield f"{rel} (not indexed)"
    if not has_h1:
        yield f"{rel} (missing feature title)"
    if not sections:
        yield f"{rel} (missing UC section)"
        return
    testing_path = (feature / "testing.md").resolve()
    for section in sections:
        section_links = extract_links(readme, section.lines)
        for field_name, pattern in REQUIRED_UC_FIELDS:
            if not any(pattern.match(line) for _, line in section.lines):
                yield f"{rel}:{section.line}: {section.uc_id} (missing UC field: {field_name})"
        if not any(link.target == testing_path for link in section_links):
            yield f"{rel}:{section.line}: {section.uc_id} (missing test link)"


def check_feature_testing(root, docs, feature, testing, has_h1, cases, refs, readme_ucs):
    rel = testing.relative_to(root).as_posix()
    readme_path = (feature / "README.md").resolve()
    if not has_h1:
        yield f"{rel} (missing testing title)"
    if readme_path not in refs.get(testing.resolve(), set()):
        yield f"{rel} (missing README link)"
    if not cases:
        yield f"{rel} (missing test cases)"

    for number, line in iter_unmasked_lines(contents(testing)):
        stripped = LINK.sub(" ", line)
        for uc_id in UC_ID.findall(stripped):
            if readme_ucs is not None and uc_id not in readme_ucs:
                yield f"{rel}:{number}: {uc_id} (unknown UC reference)"

    for case in cases:
        case_links = extract_links(testing, case.lines)
        has_uc_ref = bool(case.enclosing_ucs) or any(
            UC_ID.search(line) for _, line in case.lines
        ) or any(
            link.target.name == "README.md" and bool(UC_ANCHOR.match(link.anchor))
            for link in case_links
        )
        if not has_uc_ref:
            yield f"{rel}:{case.line}: {case.case_id} (missing UC reference)"
        has_assertion_link = any(
            link.target.is_relative_to(root) and not link.target.is_relative_to(docs)
            for link in case_links
        )
        has_manual = case.section_is_manual or any(
            MANUAL_STATUS.search(line) for _, line in case.lines
        )
        if not has_assertion_link and not has_manual:
            yield f"{rel}:{case.line}: {case.case_id} (missing assertion link or manual status)"


def check_feature_uml_types(root, feature):
    source_dir = feature / "diagrams" / "source"
    found = set()
    if source_dir.is_dir():
        for source in source_dir.glob("*.puml"):
            kind = classify_uml_type(source.stem)
            if kind:
                found.add(kind)
    rel_dir = source_dir.relative_to(root).as_posix()
    for required in REQUIRED_UML_TYPES:
        if required not in found:
            yield f"{rel_dir} (missing UML type: {required})"


def check_diagrams(root, docs, refs):
    checked_svgs = set()
    for source in sorted(docs.rglob("*.puml")):
        rel_source = source.relative_to(root).as_posix()
        yield from check_puml_text(root, source)
        if (
            source.parent.name != "source"
            or len(source.parents) < 2
            or source.parents[1].name != "diagrams"
        ):
            yield f"{rel_source} (misplaced PlantUML source)"
            continue
        folder = source.parents[1]
        image = folder / "images" / source.with_suffix(".svg").name
        checked_svgs.add(image.resolve())
        pages = [page for page in refs if page.parent == folder.parent]
        for file in (source, image):
            if not any(file.resolve() in refs[page] for page in pages):
                yield f"{file.relative_to(root).as_posix()} (not linked)"
        if not image.exists():
            yield f"{image.relative_to(root).as_posix()} (missing SVG)"
        else:
            yield from validate_svg(root, image)

    for image in sorted(docs.rglob("*.svg")):
        if (
            image.parent.name != "images"
            or len(image.parents) < 2
            or image.parents[1].name != "diagrams"
        ):
            continue
        if image.resolve() in checked_svgs:
            continue
        folder = image.parents[1]
        rel_image = image.relative_to(root).as_posix()
        yield f"{rel_image} (missing PlantUML source)"
        pages = [page for page in refs if page.parent == folder.parent]
        if not any(image.resolve() in refs[page] for page in pages):
            yield f"{rel_image} (not linked)"
        yield from validate_svg(root, image)


def _collect_feature_declarations(root, features):
    declared_ucs = {}
    declared_tests = {}
    parsed_readmes = {}
    parsed_testings = {}
    seen_ucs = {}
    seen_tests = {}
    duplicates = []

    for feature in features:
        readme = feature / "README.md"
        if readme.is_file():
            has_h1, sections = parse_readme(readme)
            parsed_readmes[feature] = (has_h1, sections)
            declared_ucs[readme.resolve()] = {section.uc_id for section in sections}
            for section in sections:
                loc = f"{readme.relative_to(root).as_posix()}:{section.line}"
                if section.uc_id in seen_ucs:
                    duplicates.append(
                        f"{loc}: {section.uc_id} (duplicate UC ID; first seen at {seen_ucs[section.uc_id]})"
                    )
                else:
                    seen_ucs[section.uc_id] = loc

        testing = feature / "testing.md"
        if testing.is_file():
            has_h1, cases = parse_testing(testing)
            parsed_testings[feature] = (has_h1, cases)
            declared_tests[testing.resolve()] = {case.case_id for case in cases}
            for case in cases:
                loc = f"{testing.relative_to(root).as_posix()}:{case.line}"
                if case.case_id in seen_tests:
                    duplicates.append(
                        f"{loc}: {case.case_id} (duplicate test case ID; first seen at {seen_tests[case.case_id]})"
                    )
                else:
                    seen_tests[case.case_id] = loc

    return declared_ucs, declared_tests, parsed_readmes, parsed_testings, duplicates


def check(root):
    contents.cache_clear()
    anchors.cache_clear()

    root = Path(root).resolve()
    docs = root / "docs"
    if not docs.is_dir():
        return

    features_dir = docs / "features"
    features = (
        sorted(
            path
            for path in features_dir.iterdir()
            if path.is_dir() and not path.name.startswith(".")
        )
        if features_dir.is_dir()
        else []
    )

    declared_ucs, declared_tests, parsed_readmes, parsed_testings, duplicates = (
        _collect_feature_declarations(root, features)
    )
    yield from duplicates

    refs = {}
    for page in sorted(docs.rglob("*.md")):
        resolved_page = page.resolve()
        unmasked = list(iter_unmasked_lines(contents(page)))
        unmasked_numbers = {number for number, _ in unmasked}
        links = extract_links(page, unmasked)
        refs[resolved_page] = {link.target for link in links}
        yield from check_markdown_links(root, page, links, declared_ucs, declared_tests)
        yield from check_markdown_text(root, page, unmasked_numbers)

    for feature in features:
        if feature.name.lower() == "product-video":
            yield f"{feature.relative_to(root).as_posix()} (legacy PV directory; use ad-video)"

        readme = feature / "README.md"
        if not readme.is_file():
            yield f"{readme.relative_to(root).as_posix()} (missing README.md)"
        else:
            has_h1, sections = parsed_readmes[feature]
            yield from check_feature_readme(root, feature, readme, has_h1, sections, refs, docs)

        testing = feature / "testing.md"
        if not testing.is_file():
            yield f"{testing.relative_to(root).as_posix()} (missing testing.md)"
        else:
            has_h1, cases = parsed_testings[feature]
            readme_ucs = declared_ucs.get(readme.resolve())
            yield from check_feature_testing(
                root, docs, feature, testing, has_h1, cases, refs, readme_ucs
            )

        yield from check_feature_uml_types(root, feature)

    yield from check_diagrams(root, docs, refs)


if __name__ == "__main__":
    problems = list(check(ROOT))
    for problem in problems:
        print(problem)
    print(f"Documentation errors: {len(problems)}")
    sys.exit(bool(problems))
