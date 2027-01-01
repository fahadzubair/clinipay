# CliniPay

**Pay your clinic bill in parts.**

Patients pay a medical bill in monthly payments, and no card is ever charged twice.

[![Tests](https://github.com/fahadzubair/clinipay/actions/workflows/tests.yml/badge.svg)](https://github.com/fahadzubair/clinipay/actions/workflows/tests.yml)

![The app holding a payment after a lost connection](docs/screenshot.png)

## The problem

A patient gets a $1,200 bill and can't pay it all today. The clinic waits, sends reminders, and often never gets the full amount.

Splitting the bill sounds simple, until a connection drops while a card is being charged. **Did the patient pay or not?** Guess "no" and you may charge a sick person twice. Guess "yes" and the clinic may never get its money.

And it all sits on top of people's health and card details, where mistakes are expensive. The average healthcare breach costs [$6.64 million][breach], and one US health insurer paid [$16 million][anthem] after attackers stole the data of almost 79 million people. So I treated every unclear case as a reason to stop, not to guess.

## The solution

1. The clinic uploads its bills from a spreadsheet file.
2. Staff send the patient a private payment link. No account is needed.
3. The patient picks 2 to 12 monthly payments and sees every date and amount first.
4. The app collects the payments that are due and updates the clinic's records.

![The page a patient sees](docs/patient-page.png)

When the answer is unclear, it follows one rule: **don't guess, check first.**

```mermaid
flowchart LR
    A["Payment<br/>is due"] --> B["Charge<br/>the card"]
    B -->|Paid| C["Mark as paid,<br/>tell the clinic"]
    B -->|No answer| F{"On hold:<br/>was the card<br/>charged?"}
    F -->|Yes| C
    F -->|"No, safe to<br/>try again"| A
    B -->|"Declined: try<br/>again in 3 days"| A
    B -->|3rd decline| E["Ask a person<br/>to help"]
    classDef start fill:#e2e8f0,stroke:#64748b,color:#0f172a
    class A start
    classDef work fill:#dbeafe,stroke:#2563eb,color:#0f172a
    class B work
    classDef check fill:#fef3c7,stroke:#d97706,color:#0f172a
    class E,F check
    classDef good fill:#dcfce7,stroke:#16a34a,color:#0f172a
    class C good
```

## The hard parts, and how they are handled

| What could go wrong | What the app does |
|---|---|
| The connection drops during a charge | Holds the payment and asks the payment provider what happened |
| Two jobs collect the same payment at once | Only one can claim it |
| The app stops halfway through a charge | Finds the unfinished payment later and checks it |
| $649.99 doesn't divide evenly by 3 | Splits to the exact cent, so the parts always add up to the bill |
| The clinic's system misses an update | Saves the update together with the payment, so it can be sent later |
| An uploaded file has mistakes | Lists every problem by row and adds nothing until it is fixed |
| The same file is uploaded twice | Spots the repeated bills and refuses them |
| A card keeps getting declined | Stops after 3 tries and flags it for a person |

Each of these has its own automated test.

## How I handled the sensitive parts

**I kept card numbers out completely.** The app only accepts a stand-in code (a "token") from the payment provider. You can't leak what you never had.

**I treated the treatment as private, not just the name.** "Eye surgery" on a bill says a lot about someone, so both are encrypted before they are saved.

**I made looking at a name a deliberate act.** Names are hidden on screen, and showing one records who looked. The history itself never contains names or card details.

**I kept clinics apart on every request.** Staff must sign in, and there are tests that try to reach another clinic's bills and fail. With HIPAA fines reaching [$2.19 million a year][hipaa] for repeating one kind of violation, and GDPR fines up to [€20 million or 4% of worldwide sales][gdpr], hiding a button isn't enough.

**I made payment links expire.** They stop working after 7 days, and the database keeps only a fingerprint of each one, so a stolen copy gives nobody a working link.

**I broke it on purpose.** I removed key payment safety rules to see if the tests would notice. One test missed it, so I made that test stronger.

[hipaa]: https://www.federalregister.gov/documents/2026/01/28/2026-01688/annual-civil-monetary-penalties-inflation-adjustment
[gdpr]: https://gdpr-info.eu/art-83-gdpr/
[anthem]: https://www.hhs.gov/hipaa/for-professionals/compliance-enforcement/agreements/anthem/index.html
[breach]: https://beckershospitalreview.com/healthcare-information-technology/cybersecurity/healthcare-data-breaches-cost-6-64m-on-average-report

## Try it in two minutes

You need Java 21.

```bash
./mvnw spring-boot:run
```

Open <http://localhost:8080> and sign in as `riverside` with the password `demo-only`. Then:

1. Click **Create plan** on the first bill, then **Collect payments due today**.
2. Click **Skip ahead one month**.
3. Choose **Charge the card, then lose the connection**, and collect again.
4. The payment goes on hold and the totals no longer match. The card was charged, but the app isn't sure.
5. Click **Check unclear payments**. The totals match again, and the card was charged only once.

To see the patient's side, click **Create payment link** on another bill and open the link. To see that clinics are kept apart, sign in as `hillside` with the same password.

Run the tests with `./mvnw test`.

## How it would run on AWS

This is a proposed design. The demo runs on one computer.

![Proposed AWS design](docs/aws-architecture.png)

## Tools, and why

| Tool | Used for |
|---|---|
| **Java 21 and Spring Boot** | The payment rules and the web service |
| **Spring Security** | Staff sign-in and blocking forged requests |
| **SQL database** (H2 in the demo, Aurora in the AWS design) | Keeping every payment step reliable |
| **HTML and JavaScript** | The staff and patient screens |
| **GitHub Actions** | Running the tests on every change |
| **AWS** (design only) | Fargate runs the app, SQS holds the work, KMS protects the keys, CloudWatch raises alerts |

## What a real launch would still need

This is a demo with made-up patients and a pretend payment provider, so it is not HIPAA, GDPR or PCI DSS compliant. Before real patients, I would add a real provider, a second sign-in step and limits on password guessing, a full access record, secure connections, ways to correct or delete data, collection on a timer, and an outside review.

## My work on a healthcare payment platform, 2026

The client is confidential. CliniPay is a new project, built in December 2026, based on the kind of problems I solved there. All code and data here are new.

| When | What I worked on |
|---|---|
| **September** | Made card payments safer: stricter secure connections, better error handling, limits on repeated requests |
| **October** | Connected clinic record systems: syncing bills, handling live updates, recovering from failed payment updates |
| **November** | Clinic setup, email and text message connections, checks on uploaded bills |
