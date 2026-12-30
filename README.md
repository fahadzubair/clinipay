# PayInParts

**Let patients pay a medical bill in parts, without ever charging a card twice.**

[![Tests](https://github.com/fahadzubair/pay-in-parts/actions/workflows/tests.yml/badge.svg)](https://github.com/fahadzubair/pay-in-parts/actions/workflows/tests.yml)

![The app holding a payment after a lost connection](docs/screenshot.png)

## The problem

A patient gets a $1,200 bill and can't pay it all today. The clinic waits, sends reminders, and often never gets the full amount.

Splitting the bill sounds simple. The hard part is what happens when something goes wrong:

- The connection drops while a card is being charged. **Did the patient pay or not?**
- If you guess "no" and try again, you may charge a sick person twice.
- If you guess "yes", the clinic may never get its money.
- All of this involves private health and payment details.

## The solution

1. The clinic uploads its bills from a spreadsheet file.
2. Staff send the patient a private payment link. No account is needed.
3. The patient picks 2 to 12 monthly payments and sees every date and amount first.
4. The app collects the payments that are due and updates the clinic's records.

![The page a patient sees](docs/patient-page.png)

When the answer is unclear, it follows one rule: **don't guess, check first.**

```mermaid
flowchart LR
    A[Payment is due] --> B[Charge the card]
    B -->|Yes| C[Mark as paid]
    B -->|Declined| D[Try again in 3 days]
    D -->|3 declines| E[Ask a person to help]
    B -->|No answer| F[Put on hold]
    F --> G{Was the card charged?}
    G -->|Yes| C
    G -->|No| H[Safe to try again]
    C --> I[Update the clinic]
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

## Protecting private information

- **Card numbers never come in.** The app only accepts a stand-in code (a "token") from the payment provider.
- **Each clinic sees only its own patients.** Staff must sign in, and every request is limited to their clinic.
- **Payment links are hard to guess and expire** after 7 days. The database keeps only a fingerprint of each link, not the link itself.
- **Names and treatments are encrypted** before they are saved.
- **Names are hidden on screen.** Showing one is recorded, with who looked.
- **The history never contains** names or card details.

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

This is a demo with made-up patients and a pretend payment provider. A real version needs a real provider, stronger sign-in (a second step and limits on password guessing), collection on a timer instead of a button, and reviews against health privacy (HIPAA) and card security (PCI DSS) rules.

## My work on a healthcare payment platform, 2026

The client is confidential. PayInParts is a new project, built in December 2026, based on the kind of problems I solved there. All code and data here are new.

| When | What I worked on |
|---|---|
| **September** | Made card payments safer: stricter secure connections, better error handling, limits on repeated requests |
| **October** | Connected clinic record systems: syncing bills, handling live updates, recovering from failed payment updates |
| **November** | Clinic setup, email and text message connections, checks on uploaded bills |
