"""Publish JUnit counts and outcomes without JVM properties, output or exception text."""

import sys
import xml.etree.ElementTree as ET
from pathlib import Path


INTEGRATION = "com.locnguyen.ecommerce.integration."
LIFECYCLE = INTEGRATION + "MockPaymentCommerceLifecycleIntegrationTest"
OPTIONAL_SUITES = {
    INTEGRATION + "ProductSearchPerformanceIntegrationTest",
    INTEGRATION + "Issue34HttpAcceptanceLabTest",
}
OPTIONAL_CASES = {
    (LIFECYCLE, "benchmarkCartAndOrderPreview"),
    (LIFECYCLE, "benchmarkSharedDataset"),
}


def copy_reports(destination, gate):
    counts = dict(passed=0, failures=0, errors=0, skipped=0)
    unexpected_skips = []
    lifecycle_passed = 0
    for directory in ("surefire-reports", "failsafe-reports"):
        for source in sorted(Path("target", directory).glob("TEST-*.xml")):
            report = ET.parse(source).getroot()
            suite = ET.Element("testsuite", {
                key: report.attrib[key]
                for key in ("name", "time", "tests", "failures", "errors", "skipped")
                if key in report.attrib
            })
            for case in report.findall("testcase"):
                identity = (case.attrib["classname"], case.attrib["name"])
                result = ET.SubElement(suite, "testcase", {
                    "classname": identity[0], "name": identity[1], "time": case.attrib["time"],
                })
                for tag, counter in (("failure", "failures"), ("error", "errors"), ("skipped", "skipped")):
                    if case.find(tag) is not None:
                        ET.SubElement(result, tag)
                        counts[counter] += 1
                        break
                else:
                    counts["passed"] += 1
                    lifecycle_passed += identity[0] == LIFECYCLE
                    continue

                if tag == "skipped":
                    print(f"SKIP {identity[0]}#{identity[1]}")
                    if gate != "verify" or (identity[0] not in OPTIONAL_SUITES and identity not in OPTIONAL_CASES):
                        unexpected_skips.append("#".join(identity))

            output = destination / gate / directory / source.name
            output.parent.mkdir(parents=True, exist_ok=True)
            ET.ElementTree(suite).write(output, encoding="utf-8", xml_declaration=True)

    print(f"{gate}: " + ", ".join(f"{key}={value}" for key, value in counts.items()))
    if not sum(counts.values()):
        sys.exit(f"{gate}: no JUnit test cases")
    if unexpected_skips:
        sys.exit("Required tests skipped: " + ", ".join(unexpected_skips))
    if gate == "verify" and not lifecycle_passed:
        sys.exit(f"{gate}: no passing MariaDB lifecycle test cases")


if __name__ == "__main__":
    copy_reports(Path(sys.argv[1]), sys.argv[2])
