"""Builds seed/samples/mortgage-assessment.test-cases.json from the sample input.

Each case is the sample applicant with one deliberate change, so every path through the model
(APPROVED / REFER / DECLINED, each red flag, the rate bands) is covered. Expected outputs list only
decisions with exact values; the Assessment context (which holds the outcome) also carries a long
decimal monthly payment that cannot round-trip through JSON exactly, so the outcome is checked via
the decisions that drive it (Red Flags, Loan To Value, income/liabilities) and named in the test.

Run:  python seed/samples/make_mortgage_test_cases.py
"""
import copy
import json
from pathlib import Path

HERE = Path(__file__).parent
SAMPLE = json.loads((HERE / "mortgage-assessment.sample-input.json").read_text(encoding="utf-8"))
CARD = "High credit-card balance with Bank X"
RENTAL = "Unverified rental income"


def variant(change):
    data = copy.deepcopy(SAMPLE)
    change(data)
    return data


def clean(d):
    d["Applicant"]["incomes"][2]["verified"] = True
    d["Liabilities"][1]["balance"] = 3000


def excellent_credit(d):
    clean(d)
    d["Applicant"]["creditScore"] = 780


def profile_risks(d):
    clean(d)
    d["Applicant"]["employment"]["yearsEmployed"] = 1
    d["Loan Request"]["property"]["address"]["country"] = "CA"


def high_ltv(d):
    d["Loan Request"]["amount"] = 390000


def low_income(d):
    clean(d)
    d["Applicant"]["incomes"] = [{"source": "salary", "monthlyAmount": 3000, "verified": True}]


CASES = [
    ("REFER - sample file: high card balance and unverified rental income", SAMPLE, {
        "Verified Monthly Income": 6500, "Monthly Liabilities": 500, "Loan To Value": 0.75,
        "Interest Rate": 0.052, "Red Flags": [CARD, RENTAL], "Arrangement Fee": 1200}),
    ("APPROVED - clean file: rental verified, card balance paid down", variant(clean), {
        "Verified Monthly Income": 7300, "Monthly Liabilities": 500, "Loan To Value": 0.75,
        "Interest Rate": 0.052, "Red Flags": [], "Arrangement Fee": 900}),
    ("APPROVED - excellent credit (780) gets the best rate", variant(excellent_credit), {
        "Interest Rate": 0.045, "Red Flags": [], "Loan To Value": 0.75}),
    ("REFER - short employment and property in another country", variant(profile_risks), {
        "Red Flags": ["Short employment history", "Property is in a different country"],
        "Interest Rate": 0.052}),
    ("DECLINED - loan-to-value 97.5% is above the 95% limit", variant(high_ltv), {
        "Loan To Value": 0.975, "Interest Rate": 0.058, "Red Flags": [CARD, RENTAL]}),
    ("DECLINED - debt-to-income above 50% on a 3,000 salary", variant(low_income), {
        "Verified Monthly Income": 3000, "Monthly Liabilities": 500, "Red Flags": []}),
]

out = [{"name": n, "inputs": i, "expectedOutputs": e} for n, i, e in CASES]
(HERE / "mortgage-assessment.test-cases.json").write_text(json.dumps(out, indent=2) + "\n", encoding="utf-8")
print(f"wrote {len(out)} test cases")
