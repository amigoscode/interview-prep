# Guided Tasks — @Transactional

The same ten tasks as [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md), step by step: the command to
run, the output you should see, why it happens, and the change to make.

Commands are for macOS and Linux. On Windows type `.\demo`, `.\inspect` and `.\check`.

The output below is copied from real runs. Proxy class names like `$Proxy128` will differ on your
machine. The balances, the timelines and the `RESULT` lines should match.

**Before you start**

```bash
cd start
docker compose up -d
```

**The bank.** Every run starts from the same four accounts: Alice 100, Bob 0, Carol 0 and
**frozen** (any deposit or withdrawal fails), Acme Ltd 1000.

**One idea to carry through every task.** `@Transactional` is a note on a method. Something has to
read the note and act on it, and that something is a **proxy** that stands between the caller and
your object. For every bug, ask three questions:

1. Did the call go **through the proxy**?
2. If yes, was a transaction **opened**, or did the method join one?
3. **How did the method end**, as the proxy saw it: returned, or threw, and threw what?

---

## Task 1: See the Money Disappear

No code in this task. You are collecting evidence.

### Run it

```bash
./demo
```

```
Scenario: transfer (Tasks 1 to 3: self-invocation)
Alice sends 50 to Carol. Carol's account is frozen, so the deposit fails
after the money has left Alice's account.
...
CALL
  transferService.transfer(ALICE, CAROL, 50)
  threw AccountFrozenException: Account 3 (Carol) is frozen
...
RESULT: MONEY LOST. Transfer failed. Sender balance: 50. Receiver balance: 0. 50 is missing.
```

The transfer failed with an exception. Alice has 50 less, Carol has nothing. The bank held 1100
and now holds 1050.

### Find it in the code

Open `TransferService`:

```java
public void transfer(long fromId, long toId, long amount) {
    ...
    moveMoney(fromId, toId, amount);
}

@Transactional
public void moveMoney(long fromId, long toId, long amount) {
    ...withdraw from the sender, save...
    Account to = accounts.require(toId);
    to.deposit(amount);          // fails here when the receiver is frozen
    accounts.save(to);
}
```

`moveMoney` is `@Transactional`. The demo called `transfer`, which is not, and `transfer` calls
`moveMoney`. It looks fine.

### See the SQL and the transactions

`./demo --sql` prints every statement:

```
  transferService.transfer(ALICE, CAROL, 50)
        sql> select a1_0.id,a1_0.balance,a1_0.frozen,a1_0.owner from accounts a1_0 where a1_0.id=?
        sql> select a1_0.id,a1_0.balance,a1_0.frozen,a1_0.owner from accounts a1_0 where a1_0.id=?
        sql> update accounts set balance=?,frozen=?,owner=? where id=?
        sql> select a1_0.id,a1_0.balance,a1_0.frozen,a1_0.owner from accounts a1_0 where a1_0.id=?
  threw AccountFrozenException: Account 3 (Carol) is frozen
```

One `update`: Alice's debit. Then Carol is loaded, the deposit throws, and nothing puts Alice's
balance back. Now run `./inspect` and read the TIMELINE:

```
TIMELINE of transferService.transfer(ALICE, CAROL, 50)
  inside TransferService.transfer   transaction: NONE
  inside TransferService.moveMoney   transaction: NONE
  BEGIN     SimpleJpaRepository.findById (read-only)
  COMMIT    SimpleJpaRepository.findById
  BEGIN     SimpleJpaRepository.save
  COMMIT    SimpleJpaRepository.save
  BEGIN     SimpleJpaRepository.findById (read-only)
  COMMIT    SimpleJpaRepository.findById
  threw AccountFrozenException: Account 3 (Carol) is frozen
```

- `inside TransferService.moveMoney   transaction: NONE`. The method with `@Transactional` on it
  ran with **no transaction**.
- Three transactions did run, and none of them is yours. Spring Data's repository methods are
  transactional themselves: when nobody has opened a transaction, each call opens one, does its
  work and commits.
- The second one, `SimpleJpaRepository.save`, is Alice's debit. It was **committed** on the spot.
  When the deposit failed there was nothing left to roll back.

(Why does `save` run a `select` first? Without a transaction the account you loaded is no longer
tracked by Hibernate, so `save` loads it again before writing it.)

In the BEANS table above the timeline, `transferService` says `yes, subclass`: it **is** a proxy,
so Spring did see the annotation. Then why no transaction? That is Task 2.

---

## Task 2: Fix the Self-Invocation

### How `@Transactional` works

Spring does not change your class. At startup, for every bean that has `@Transactional` somewhere,
it generates a **subclass** (`TransferService$$SpringCGLIB$$0`) and gives an object of that subclass
to every other bean that asks for a `TransferService`. That object is the **proxy**. It holds a
reference to your real object. In effect:

```java
class TransferService$$SpringCGLIB$$0 extends TransferService {

    TransferService target;              // your real object

    @Override
    public void moveMoney(long fromId, long toId, long amount) {   // has @Transactional
        open a transaction (or join the one that is already open)
        try {
            target.moveMoney(fromId, toId, amount);
            commit
        } catch (RuntimeException | Error e) {
            roll back
            throw e;
        }
    }

    // transfer has no @Transactional: its override only calls target.transfer(...)
}
```

Now follow the demo's call:

```
demo  ->  proxy.transfer()          no annotation on transfer: just pass the call on
            ->  target.transfer()   your code
                  ->  this.moveMoney()    "this" is the target, NOT the proxy
```

Inside your object, `moveMoney(...)` means `this.moveMoney(...)`, and `this` is your object. The
call never passes through the proxy, so nobody reads the annotation. This is
**self-invocation**. The rule: **only a call that comes through the proxy can start a
transaction**. In practice that means a call from another bean.

### Before

`./check 2`:

```
Task 2: Fix the self-invocation
  [FAIL] Transfer: when the receiver's account is frozen, the sender keeps the money and nothing is missing
           ...
  [FAIL] Transfer: the whole transfer runs in ONE database transaction, and the failure rolls it back
           [database transactions opened by one transfer]
           expected: 1L
           but was: 3L
  [PASS] Transfer: a transfer that succeeds moves the money
  1 of 3 pass
```

The third test passes, and that is the trap. When nothing fails, the missing transaction is
invisible. This bug survives testing and shows up in production.

### The change

In `TransferService`, put `@Transactional` on the method that is called from outside:

```java
@Transactional
public void transfer(long fromId, long toId, long amount) {
    TransactionTrace.record("TransferService.transfer");
    if (fromId == toId) {
        throw new IllegalArgumentException("Cannot transfer to the same account");
    }
    moveMoney(fromId, toId, amount);
}
```

That is the whole fix. `this.moveMoney()` still skips the proxy, and it no longer matters: the
transaction is already open on this thread, and everything `moveMoney` does happens inside it.

**Other fixes**, for when the outer method must not be transactional:

- Move `moveMoney` to **another bean** and inject it. The call then goes through that bean's proxy
  (Task 4 uses this split: a job that is not transactional calls a service that is).
- Use `TransactionTemplate` and open the transaction in code: `template.executeWithoutResult(...)`.
- Inject the bean into itself and call `self.moveMoney()`. It works. Most teams consider it a smell.

### After

`./demo` prints
`RESULT: OK. Transfer failed and was rolled back. Sender balance: 100. Receiver balance: 0. Nothing is missing.`
and `./check 2` prints `3 of 3 pass`.

---

## Task 3: Inspect the Proxy

### Step 1 and 2: who is a proxy

Run `./inspect`:

```
BEANS
  bean                  proxy?          class of the object Spring hands out  the class behind it
  --------------------  --------------  ------------------------------------  --------------------
  ...
  visibilityCaller      no              VisibilityCaller                      VisibilityCaller
  ...
  standingOrderJob      no              StandingOrderJob                      StandingOrderJob
  transferService       yes, subclass   TransferService$$SpringCGLIB$$0       TransferService
  ...
  accountRepository     yes, interface  $Proxy128                             SimpleJpaRepository
```

- `TransferService$$SpringCGLIB$$0` is a subclass of your `TransferService`, generated at startup
  by CGLIB.
- `standingOrderJob` and `visibilityCaller` are **not** proxies. Neither class has
  `@Transactional` anywhere. Spring only wraps a bean when there is something to do.
- The repositories are proxies of another kind (`yes, interface`): you wrote an interface, and
  Spring generated the object behind it. The work is done by Spring Data's `SimpleJpaRepository`,
  which is where the `SimpleJpaRepository.save` transactions in Task 1 came from.

### Step 3 to 5: the timeline after the fix

`./inspect --sql`:

```
TIMELINE of transferService.transfer(ALICE, CAROL, 50)
  BEGIN     TransferService.transfer
      inside TransferService.transfer   transaction: TransferService.transfer
      inside TransferService.moveMoney   transaction: TransferService.transfer
        sql> select a1_0.id,a1_0.balance,a1_0.frozen,a1_0.owner from accounts a1_0 where a1_0.id=?
        sql> select a1_0.id,a1_0.balance,a1_0.frozen,a1_0.owner from accounts a1_0 where a1_0.id=?
  ROLLBACK  TransferService.transfer
  threw AccountFrozenException: Account 3 (Carol) is frozen
```

One transaction instead of three, named after `transfer`, the method whose proxy call opened it.
It ends in `ROLLBACK` because a `RuntimeException` came out of `transfer`.

`moveMoney`'s own annotation is still never read on this path. It runs in a transaction because
one is already open on the thread. The repository calls join it for the same reason: there is no
`SimpleJpaRepository.save` line any more.

And there is no `update` at all. Inside a transaction, Hibernate keeps your changes in memory and
sends them just before the commit (the **flush**). The commit never came, so the `update` was never
sent. The rollback had nothing to undo in the database.

### Step 6 and 7

Remove `@Transactional` from `moveMoney` and run `./check 2`: still 3 of 3. On this path the
annotation does nothing; it only matters if another bean calls `moveMoney` directly. Put it back.
`./check 3` passes from the start (2 of 2). `ProxyIT` shows how a test tells a proxy from your
class.

---

## Task 4: Fix the Rollback Rules

In Task 2 there was no transaction. Here there is one, the call goes through the proxy, and the
proxy **commits** when you wanted a rollback. Two ways to get there.

### Part 1: the bill

`./demo --scenario bill` and `./inspect --scenario bill`:

```
RESULT: MONEY LOST. Bill payment failed. Sender balance: 50. Receiver balance: 0. 50 is missing.

TIMELINE of billService.payBill(ALICE, CAROL, 50)
  BEGIN     BillService.payBill
      inside BillService.payBill   transaction: BillService.payBill
  COMMIT    BillService.payBill
  threw BillRejectedException: Biller Carol cannot receive payments
```

A transaction was opened. The method threw. And the transaction ended in **`COMMIT`**.
`BillRejectedException extends Exception`, not `RuntimeException`: it is a **checked** exception.

**Spring's default rule: roll back for `RuntimeException` and `Error`. Commit for a checked
exception.** The thinking: a checked exception is part of the method's signature, an expected
outcome the caller must handle, so it is treated like a kind of return value. It surprises most
people once. Two tests in `RollbackRulesTest` state the rule, and pass from the start.

**The change.** In `BillService`:

```java
@Transactional(rollbackFor = BillRejectedException.class)
public void payBill(long payerId, long billerId, long amount) throws BillRejectedException {
```

The other fix is to make `BillRejectedException` extend `RuntimeException`. Both pass the tests.
Many teams only use unchecked exceptions in their services for this reason; some write
`rollbackFor = Exception.class` everywhere.

### Part 2: the standing order

`./demo --scenario standing-order` and `./inspect --scenario standing-order`:

```
RESULT: MONEY LOST. Standing order failed. Sender balance: 50. Receiver balance: 0. 50 is missing.

TIMELINE of standingOrderJob.run(ALICE, CAROL, 50)
  BEGIN     StandingOrderService.execute
      inside StandingOrderService.execute   transaction: StandingOrderService.execute
  COMMIT    StandingOrderService.execute
  returned false (the payment failed)
```

The job said "failed", correctly. Alice lost 50 anyway, and the timeline says `COMMIT` again. Open
`StandingOrderService.execute`:

```java
@Transactional
public boolean execute(long fromId, long toId, long amount) {
    try {
        ...debit...
        ...credit...          // throws AccountFrozenException
        return true;
    } catch (RuntimeException e) {
        return false;
    }
}
```

The exception is a `RuntimeException` this time, but it is caught **inside** the method. The proxy
only knows how your method ended, and this one ended with `return false`. As far as the proxy can
tell it succeeded, so it commits the half that was done: the debit. **The exception is the
signal.** If it does not leave the transactional method, there is no rollback.

**The change.** The job must still return true or false and never throw, so move the `try/catch`
out of the transaction, into the job. `StandingOrderService`:

```java
@Transactional
public void execute(long fromId, long toId, long amount) {
    TransactionTrace.record("StandingOrderService.execute");

    Account from = accounts.require(fromId);
    from.withdraw(amount);
    accounts.save(from);

    Account to = accounts.require(toId);
    to.deposit(amount);
    accounts.save(to);
}
```

`StandingOrderJob`:

```java
public boolean run(long fromId, long toId, long amount) {
    try {
        standingOrders.execute(fromId, toId, amount);
        return true;
    } catch (RuntimeException e) {
        // By the time we get here the transaction has already been rolled back.
        return false;
    }
}
```

Now the exception leaves `execute`, the proxy rolls back and rethrows, and the job catches it. The
job is not transactional and does not need to be.

A second fix keeps the `try/catch` where it was: in the `catch`, call
`TransactionAspectSupport.currentTransactionStatus().setRollbackOnly()`. It passes the tests too,
but ties your business code to Spring's transaction API. Prefer the first fix.

### After

```bash
./demo --scenario bill
./demo --scenario standing-order
./check 4
```

```
RESULT: OK. Bill payment failed and was rolled back. Sender balance: 100. Receiver balance: 0. Nothing is missing.
RESULT: OK. Standing order failed and was rolled back. Sender balance: 100. Receiver balance: 0. Nothing is missing.
...
  8 of 8 pass
```

Run `./check` too: Task 2 must still be green.

---

## Task 5: Inspect Commit and Rollback

### Step 1 to 3: the fixed timelines

- `./inspect --scenario bill` now ends in `ROLLBACK  BillService.payBill`: same exception, same
  code path, only the last word changed.
- `./demo --scenario bill --sql` shows two `select`s and no `update`. Before the fix there was a
  third line, `update accounts set balance=? ...`, sent at commit time. As in Task 3, the change
  was still in memory when the rollback came.
- `./inspect --scenario standing-order` prints `ROLLBACK  StandingOrderService.execute` **before**
  `returned false`: the job caught the exception after the proxy had rolled back.

### Step 4 to 6: rollback-only

Open the exhibit:

```java
// PayrollService
@Transactional
public int payEveryone(long employerId, List<Long> employeeIds, long salary) {
    int paid = 0;
    for (long employeeId : employeeIds) {
        try {
            salaryPayer.pay(employerId, employeeId, salary);     // another bean, @Transactional
            paid++;
        } catch (AccountFrozenException e) {
            // Skip this employee and carry on with the next one.
        }
    }
    return paid;
}
```

This looks like the fix you just made: the `try/catch` is in the caller, and the method that
throws is a `@Transactional` method of another bean. So Alice and Bob should be paid and Carol
skipped. Run `./demo --scenario payroll`, then `./inspect --scenario payroll`:

```
RESULT: NOBODY PAID. payEveryone caught the exception and carried on, but the commit was refused: UnexpectedRollbackException. Alice: 100. Bob: 0.

TIMELINE of payrollService.payEveryone(ACME, [ALICE, BOB, CAROL], 100)
  BEGIN     PayrollService.payEveryone
      inside PayrollService.payEveryone   transaction: PayrollService.payEveryone
      inside SalaryPayer.pay   transaction: PayrollService.payEveryone
      inside SalaryPayer.pay   transaction: PayrollService.payEveryone
      inside SalaryPayer.pay   transaction: PayrollService.payEveryone
  ROLLBACK  PayrollService.payEveryone (commit was asked for, but the transaction was marked rollback-only)
  threw UnexpectedRollbackException: Transaction silently rolled back because it has been marked as rollback-only
```

Nobody was paid, and the exception is one that no line of your code throws. In order:

1. `payEveryone` opened a transaction.
2. Each `salaryPayer.pay` call went through `SalaryPayer`'s proxy. Its `@Transactional` has the
   default propagation, `REQUIRED`: **use the caller's transaction if there is one**. So all three
   ran inside `PayrollService.payEveryone`. There is one `BEGIN` in the whole timeline.
3. Carol's `pay` threw. `SalaryPayer`'s proxy had to roll back, but the transaction is not its
   own. So it **marked the shared transaction "rollback-only"** and passed the exception on.
4. `payEveryone` caught the exception and returned 2.
5. `PayrollService`'s proxy saw a normal return and asked for a commit. The transaction manager
   found the mark, rolled back instead, and threw `UnexpectedRollbackException` so the caller
   would know.

Once one participant has said "roll back", catching the exception cannot take that back. With
`REQUIRED` there is no "inner transaction": there is one transaction with several methods in it.

### Step 7: what would you do

- **All or nothing**: do not catch the exception. The code already behaves this way, just with a
  confusing error.
- **Each salary on its own**: remove `@Transactional` from `payEveryone`, so each `pay` opens and
  commits its own, or make `pay` `REQUIRES_NEW` (Task 6). What you give up: if the run crashes half
  way, half the staff has been paid, and you need a way to know who.

`./check 5` passes from the start (2 of 2).

---

## Task 6: Fix the Propagation

### Before

`./demo --scenario atm` and `./inspect --scenario atm`:

```
RESULT: AUDIT ROW LOST. The withdrawal was refused and rolled back, and the audit row was rolled back with it. Audit rows: 0.

TIMELINE of atmService.withdraw(ALICE, 500)
  BEGIN     AtmService.withdraw
      inside AtmService.withdraw   transaction: AtmService.withdraw
      inside AuditService.record   transaction: AtmService.withdraw
  ROLLBACK  AtmService.withdraw
  threw InsufficientFundsException: Account 1 holds 100, cannot take out 500
```

The rollback is correct: Alice still has 100. But the audit row, written before the money was
taken, is gone. It was written in the withdrawal's transaction: `AuditService.record` has the
default propagation, `REQUIRED`, so it joined. One transaction, one rollback.

### Propagation

Propagation answers one question: **this method is called while a transaction is already open.
What now?**

| Propagation | A transaction is already open | No transaction is open |
|---|---|---|
| `REQUIRED` (the default) | join it | open one |
| `REQUIRES_NEW` | pause it, open a second one, commit or roll back the second one, resume the first | open one |

There are five more (`SUPPORTS`, `MANDATORY`, `NOT_SUPPORTED`, `NEVER`, `NESTED`). These two are
the ones you will be asked about.

### The change

In `AuditService` (import `org.springframework.transaction.annotation.Propagation`):

```java
@Transactional(propagation = Propagation.REQUIRES_NEW)
public void record(String action, String detail) {
    TransactionTrace.record("AuditService.record");
    auditLog.save(new AuditEntry(action, detail));
}
```

This works because `record` is a method of **another bean**: `AtmService` calls it through
`AuditService`'s proxy. As a private helper inside `AtmService`, the same annotation would do
nothing. That is Task 2 again.

### After

`./demo --scenario atm` lists the `ATM_WITHDRAWAL_ATTEMPT` row under AUDIT LOG and prints
`RESULT: OK. The withdrawal was refused and rolled back. The audit row survived. Audit rows: 1.`
`./check 6` prints `3 of 3 pass`.

---

## Task 7: Inspect REQUIRED and REQUIRES_NEW

### Step 1 and 2: two transactions

`./inspect --scenario atm --sql`:

```
TIMELINE of atmService.withdraw(ALICE, 500)
  BEGIN     AtmService.withdraw
      inside AtmService.withdraw   transaction: AtmService.withdraw
      BEGIN     AuditService.record
          inside AuditService.record   transaction: AuditService.record
        sql> insert into audit_log (action,created_at,detail) values (?,?,?)
      COMMIT    AuditService.record
        sql> select a1_0.id,a1_0.balance,a1_0.frozen,a1_0.owner from accounts a1_0 where a1_0.id=?
  ROLLBACK  AtmService.withdraw
  threw InsufficientFundsException: Account 1 holds 100, cannot take out 500
```

- Two `BEGIN` lines. The second transaction is opened while the first is still open.
- Inside `AuditService.record` the active transaction is now its own.
- The `insert` is sent and **committed** before the withdrawal even loads the account.
- Then the withdrawal's transaction rolls back. A commit is final: nothing later can undo it.

### Step 3: the cost

While `AuditService.record` runs, the withdrawal's transaction is paused but still holds its
connection, and the audit transaction needs a **second** one. If all 10 connections of the pool
(the HikariCP default) are held by outer transactions that each ask for a second, they wait for
each other until a timeout. And if the outer transaction has **changed a row** that the inner one
also changes, the inner one waits for the outer one's lock while the outer one waits for it: the
request hangs.

### Step 4 and 5: REQUIRES_NEW in the wrong place

Open the exhibit:

```java
// SplitTransferService
@Transactional
public void transfer(long fromId, long toId, long amount) {
    ledger.debit(fromId, amount);     // Ledger.debit  is @Transactional(propagation = REQUIRES_NEW)
    ledger.credit(toId, amount);      // Ledger.credit is @Transactional(propagation = REQUIRES_NEW)
}
```

No self-invocation, no checked exception, no `try/catch`. Everything is `@Transactional`. Run
`./demo --scenario requires-new-trap`, then `./inspect --scenario requires-new-trap`:

```
RESULT: MONEY LOST. Transfer failed. Sender balance: 50. Receiver balance: 0. 50 is missing.

TIMELINE of splitTransferService.transfer(ALICE, CAROL, 50)
  BEGIN     SplitTransferService.transfer
      inside SplitTransferService.transfer   transaction: SplitTransferService.transfer
      BEGIN     Ledger.debit
          inside Ledger.debit   transaction: Ledger.debit
      COMMIT    Ledger.debit
      BEGIN     Ledger.credit
          inside Ledger.credit   transaction: Ledger.credit
      ROLLBACK  Ledger.credit
  ROLLBACK  SplitTransferService.transfer
  threw AccountFrozenException: Account 3 (Carol) is frozen
```

The bug of Task 1 is back. The debit **committed** in its own transaction. The credit and the
outer transaction rolled back, undoing nothing: all the work happened in the inner ones.

> **`REQUIRED` vs `REQUIRES_NEW`: the outer transaction crashes. What happens to the inner one?**
>
> With `REQUIRED` there is no inner transaction. The inner method joined the outer one, so its
> work is rolled back with everything else. With `REQUIRES_NEW` the inner method ran in a separate
> transaction that had already committed when the outer one crashed. Its work stays.

For an audit row, "stays" is what you want. For a debit, it is lost money. `REQUIRES_NEW` means
"this does **not** belong to the caller's unit of work", and a debit and its credit are one unit.

The other direction, the inner one fails: with `REQUIRES_NEW` only the inner transaction rolls
back, and an outer method that catches the exception can still commit. With `REQUIRED` you get
the rollback-only mark of Task 5. The two tests of `./check 7` pin down both directions.

### Step 6: back to the payroll

`REQUIRES_NEW` on `SalaryPayer.pay` would give every salary its own transaction. Carol's failure
would roll back only Carol's, the `catch` in `payEveryone` would do what its author hoped, and
Alice and Bob would be paid. The price: if `payEveryone` fails **after** the loop, Alice and Bob
keep their salaries. That may be right for a payroll. Decide it on purpose.

---

## Task 8: Fix the Annotations That Do Nothing

### Part 1: the fee

`./demo --scenario fee` and `./inspect --scenario fee`:

```
CALL
  feeService.chargeMonthlyFee(ALICE)
  threw NullPointerException: Cannot invoke "com.amigoscode.transactional.account.AccountRepository.require(long)" because "this.accounts" is null
...
RESULT: FEE NOT CHARGED. chargeMonthlyFee threw NullPointerException. Alice: 100.

TIMELINE of feeService.chargeMonthlyFee(ALICE)
  inside FeeService.chargeMonthlyFee   transaction: NONE
  threw NullPointerException: ...
```

Open `FeeService`:

```java
private final AccountRepository accounts;          // set in the only constructor

@Transactional
public final void chargeMonthlyFee(long accountId) {
    Account account = accounts.require(accountId);
```

The field is `final` and set in the only constructor. It cannot be null. And `transaction: NONE`,
although the call came from another bean.

**Why.** The proxy is a subclass of `FeeService`. To add the transaction it has to **override**
`chargeMonthlyFee`, and Java does not let a subclass override a `final` method. So the call runs
the inherited code, your code, **on the proxy object itself**, not on your real object. The proxy
is a shell: Spring creates it without calling your constructor, because it only passes calls on.
Its `accounts` field was never set.

Spring warned you at startup. The tools hide startup logs, so run the application once with
`./mvnw -q spring-boot:run`:

```
WARN ... o.s.aop.framework.CglibAopProxy : Public final method [public final void com.amigoscode.transactional.fee.FeeService.chargeMonthlyFee(long)] cannot get proxied via CGLIB, consider removing the final marker or using interface-based JDK proxies.
```

(A second warning like it, for `VisibilityExhibit.finalMethod`, is the Task 9 exhibit and stays.)

**The change.** Remove `final`:

```java
@Transactional
public void chargeMonthlyFee(long accountId) {
```

A `final` **class** is the same problem, except that Spring fails at startup because it cannot
create the subclass (which is why Kotlin projects use the `kotlin-spring` compiler plugin).

### Part 2: the rename

`./demo --scenario rename` and `./inspect --scenario rename`:

```
RESULT: CHANGE LOST. rename returned normally, but the owner is still "Alice".

TIMELINE of accountService.rename(ALICE, "Alice Smith")
  BEGIN     AccountService.rename (read-only)
      inside AccountService.rename   transaction: AccountService.rename (read-only)
  COMMIT    AccountService.rename
  returned normally
```

No exception, no log line, no change. There is a transaction and it committed. Read the brackets:
`(read-only)`. Open `AccountService`:

```java
@Service
@Transactional(readOnly = true)
public class AccountService {
    public long balanceOf(long accountId) { ... }
    public void rename(long accountId, String newOwner) { ... accounts.save(account); }
}
```

`@Transactional` on a class applies to every public method. Read-only is right for `balanceOf`.
Then someone added `rename`. `./demo --scenario rename --sql` shows one `select` and no `update`,
even though the code calls `save`.

**What `readOnly = true` does.** It tells Hibernate nothing will change in this transaction, so do
not track changes and do not send any. That saves memory and time on reads. The other side: when
you do change an entity, Hibernate never looks, so it never writes. It does not throw or warn.

**The change.** An annotation on a method overrides the one on the class:

```java
@Transactional
public void rename(long accountId, String newOwner) {
```

### After

```bash
./demo --scenario fee
./demo --scenario rename
./check 8
```

```
RESULT: OK. The fee was charged. Alice: 95.
RESULT: OK. The owner is now "Alice Smith".
...
  4 of 4 pass
```

`./check` should now end with `All tasks: 32 of 32 pass`.

---

## Task 9: Inspect What a Proxy Cannot Do

### Step 1 to 3: which methods can be transactional

`./demo --scenario visibility`:

```
  method           how the call arrives             transaction active  injected fields
  ---------------  -------------------------------  ------------------  ---------------
  public           through the proxy                yes                 set
  protected        through the proxy                yes                 set
  package-private  through the proxy                yes                 set
  public final     runs on the proxy object itself  NO                  NULL
  private          this.privateMethod()             NO                  set

RESULT: 3 of 5 methods ran in a transaction. The other 2 carry @Transactional too, and it did nothing.
```

`VisibilityExhibit` has five methods with the same body and the same `@Transactional`.
`VisibilityCaller`, another bean in the same package, calls each of them. Everything follows from
one fact: **the proxy is a subclass**.

- **public, protected, package-private**: a subclass can override all three, so the transaction
  is there.
- **final**: cannot be overridden. The code runs on the proxy object, with no transaction and
  `null` fields: the `NullPointerException` of Task 8.
- **private**: cannot be overridden or called from another class. The only caller is the class
  itself, through `this`: the self-invocation of Task 2.

> **"`@Transactional` only works on public methods."** It was true up to Spring 5. Since Spring 6,
> protected and package-private methods are transactional too when the proxy is a subclass, which
> is the default in Spring Boot. The table above was produced on Spring Framework 7. What still
> does not work: `private`, `final` and `static`. (An interface-based proxy can only intercept the
> interface's methods, which are public.) In an interview, say what is true today and that it used
> to be different, then explain it from "the proxy is a subclass". Public is still the sensible
> choice: the method has to be called from another bean anyway.

### Step 4 and 5: the fee and the rename, fixed

`./inspect --scenario fee` now shows `BEGIN`, `inside FeeService.chargeMonthlyFee   transaction:
FeeService.chargeMonthlyFee`, `COMMIT`. `./inspect --scenario rename` shows the same shape, and
`(read-only)` is gone. `./demo --scenario rename --sql` now has the `update`:

```
        sql> select a1_0.id,a1_0.balance,a1_0.frozen,a1_0.owner from accounts a1_0 where a1_0.id=?
        sql> update accounts set balance=?,frozen=?,owner=? where id=?
```

### Step 6: what readOnly does and does not do

`./check 9` passes from the start (4 of 4). Read the two `readOnly` test names: two different
things happen in a read-only transaction, and `ProxyLimitsIT` shows both:

- You **change an entity**: nothing is written, nothing is thrown. Hibernate was told not to look.
- You send an **`UPDATE` statement yourself** (plain SQL, or a `@Modifying` query): Spring also set
  the connection to read-only, and Postgres refuses it with
  `cannot execute UPDATE in a read-only transaction`.

The quiet one is the one that bites. `readOnly = true` is not a security feature and is not
required for reading. It is an optimisation and a statement of intent: use it on methods that only
read.

---

## Task 10: Name the Pitfall

Use the three questions from the top of this file: through the proxy? transaction opened or
joined? how did the method end?

| # | Case | What happens | Scenario |
|---|---|---|---|
| 1 | Public method without `@Transactional` calls a `@Transactional` method of the same class; the second half throws | No transaction. Each repository call commits on its own. The first half stays | `transfer` |
| 2 | `@Transactional` method throws `IOException` | Checked exception: **commit**. The first half stays | `bill` |
| 3 | `@Transactional` method catches everything and returns `false` | The method returned: **commit**. The first half stays | `standing-order` |
| 4 | Outer calls inner (`REQUIRED`) on another bean; inner throws; outer catches | Inner marks the shared transaction rollback-only. Outer's commit fails with `UnexpectedRollbackException`. Nothing is saved | `payroll` |
| 5 | Same, inner is `REQUIRES_NEW` | Only the inner transaction rolls back. The outer one commits its own work | `./check 7`, second test |
| 6 | Inner `REQUIRES_NEW` succeeds, then outer throws | Inner is already committed and stays. Outer rolls back | `requires-new-trap`, and `atm` |
| 7 | `@Transactional public final` method | Not overridden by the proxy: no transaction, and the fields are `null` | `fee` |
| 8 | Class is `readOnly = true`, method changes an entity | Commit, and the change is never written. No error | `rename` |
| 9 | Slow HTTP call inside the transaction, nothing fails | No data bug. The transaction holds a database connection, and any row locks it has taken, for 30 seconds. Under load the pool runs out and unrelated requests wait. And if the transaction fails afterwards, the remote call cannot be rolled back | not in this project |

For case 9, keep the remote call out of the transaction: call the provider first, then open a
short transaction to store the result. The [Locking project](../08-locking/) shows what a slow
call does while a row lock is held.

### All the scenarios, start against solution

| Scenario | In `start/` | In `solution/` |
|---|---|---|
| `transfer` | MONEY LOST, 50 missing | OK, rolled back |
| `bill` | MONEY LOST, 50 missing | OK, rolled back |
| `standing-order` | MONEY LOST, 50 missing | OK, rolled back |
| `payroll` | NOBODY PAID (exhibit) | the same |
| `atm` | AUDIT ROW LOST | OK, audit row survived |
| `requires-new-trap` | MONEY LOST, 50 missing (exhibit) | the same |
| `fee` | FEE NOT CHARGED, `NullPointerException` | OK, Alice 95 |
| `rename` | CHANGE LOST | OK, "Alice Smith" |
| `visibility` | 3 of 5 (exhibit) | the same |

### How to say it in an interview

**"What is a transaction?"**

> "A group of database changes that succeed or fail as one unit. The usual example is a bank
> transfer: the debit and the credit must both happen or neither. The properties are ACID. Atomic:
> all or nothing. Consistent: the data goes from one valid state to another. Isolated: other
> transactions do not see my half-finished work. Durable: once it is committed it survives a
> crash."

**"How does `@Transactional` work internally?"**

> "Spring wraps the bean in a proxy. By default that is a generated subclass of my class, and it
> is the proxy that gets injected into other beans. When another bean calls a `@Transactional`
> method, the call lands on the proxy first. The proxy opens a transaction, or joins the one that
> is already open on the thread, then calls my real method. If the method returns, it commits. If
> it throws a `RuntimeException` or an `Error`, it rolls back.
>
> Most of the pitfalls follow from that. A call to a method on `this` does not go through the
> proxy, so the annotation is ignored: that is self-invocation. A checked exception commits by
> default, so I use `rollbackFor`. If I catch the exception inside the method, the proxy sees a
> normal return and commits. And because the proxy is a subclass, it cannot intercept private or
> final methods."

**"`REQUIRED` vs `REQUIRES_NEW`: the outer transaction crashes. What happens to the inner one?"**

> "With `REQUIRED`, the default, there is no inner transaction. The inner method joined the outer
> one, so it is rolled back with it. With `REQUIRES_NEW` the outer transaction is paused and the
> inner method runs in a separate one, which has already committed by the time the outer one
> crashes, so its changes stay. I use `REQUIRES_NEW` for things like an audit row that must
> survive the failure. I would not use it for part of the same business operation, and I keep in
> mind that it needs a second connection while the outer one waits."

Then be ready for the follow-ups in "Questions to Ask Afterwards" at the end of
[`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md).

---

## Clean up

```bash
docker compose down
```
