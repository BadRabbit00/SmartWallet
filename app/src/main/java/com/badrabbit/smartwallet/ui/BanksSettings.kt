package com.badrabbit.smartwallet.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.badrabbit.smartwallet.data.AccountEntity
import com.badrabbit.smartwallet.data.CardEntity
import com.badrabbit.smartwallet.data.SourceConfig
import com.badrabbit.smartwallet.domain.AccountKind
import com.badrabbit.smartwallet.domain.SourceKind
import com.badrabbit.smartwallet.parse.AmountParser
import com.badrabbit.smartwallet.pipeline.AccountState

/** Строка списка «банк → счёт → карта»: либо счёт, либо карта под ним. */
private sealed interface BankRow {
    data class Account(val state: AccountState) : BankRow
    data class Card(val card: CardEntity) : BankRow
}

/**
 * Настройки «Банки и карты». Банк — приложение, от которого приходят уведомления.
 * У банка счета, у счёта карты. Деньги лежат на счёте; карта нужна, чтобы операция нашла свой счёт.
 */
@Composable
fun BanksSettings(vm: WalletViewModel) {
    val sources by vm.settings.sources.collectAsStateWithLifecycle()
    val money by vm.money.collectAsStateWithLifecycle()
    val cards by vm.cards.collectAsStateWithLifecycle()
    var editAccount by remember { mutableStateOf<AccountState?>(null) }
    var editCard by remember { mutableStateOf<CardEntity?>(null) }

    val banks = sources.filter { it.kind == SourceKind.BANK }
    val known = banks.map { it.packageName }.toSet()
    // Группы: подключённые банки, затем счета без банка, затем наличные.
    val groups = banks.map { b -> b.label to money.accounts.filter { it.account.kind == AccountKind.BANK && it.account.packageName == b.packageName } } +
        listOf(
            "Без банка" to money.accounts.filter { it.account.kind == AccountKind.BANK && it.account.packageName !in known },
            "Наличные" to money.accounts.filter { it.account.kind == AccountKind.CASH },
        ).filter { it.second.isNotEmpty() }

    Column(verticalArrangement = Arrangement.spacedBy(Eva.Gap)) {
        Text(
            "Банк — это приложение, от которого приходят уведомления. Деньги лежат на счёте, а карта нужна, чтобы операция нашла свой счёт: " +
                "кошелёк пишет последние цифры карты, банк — её название. Счёт и карта появляются сами с первой операцией, здесь их можно поправить.",
            Modifier.padding(horizontal = 10.dp), style = EvaType.Xs, color = Eva.Fg3,
        )
        for ((title, accounts) in groups) {
            Column {
                SegHeader(title, aside = if (accounts.isEmpty()) null else "счетов: ${accounts.size}")
                if (accounts.isEmpty()) EmptyRow("Счетов пока нет. Появится сам с первым уведомлением этого банка.")
                val rows = accounts.flatMap { a -> listOf<BankRow>(BankRow.Account(a)) + cards.filter { it.accountId == a.account.id }.map(BankRow::Card) }
                SegList(rows, onClick = { r ->
                    when (r) {
                        is BankRow.Account -> editAccount = r.state
                        is BankRow.Card -> editCard = r.card
                    }
                }) { r ->
                    when (r) {
                        is BankRow.Account -> {
                            val a = r.state.account
                            ToneIcon(if (a.kind == AccountKind.CASH) "payments" else "account_balance", if (a.kind == AccountKind.CASH) 3 else 4)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(a.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(a.iban ?: if (a.kind == AccountKind.CASH) "наличные" else "счёт", style = EvaType.Xs, color = Eva.Fg3, maxLines = 1)
                            }
                            r.state.balanceMinor?.let { Text(money(it / 100 * 100, "KZT"), style = EvaType.Num) }
                        }
                        is BankRow.Card -> {
                            Sym("credit_card", Modifier.padding(start = 40.dp), tint = Eva.Fg3)
                            Text(r.card.name, Modifier.weight(1f), color = Eva.Fg2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("•• ${r.card.mask}", style = EvaType.Num, color = Eva.Fg3)
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End)) {
            EvaButton(
                "Карта", icon = "add", enabled = money.accounts.any { it.account.kind == AccountKind.BANK },
                onClick = { editCard = CardEntity(accountId = money.accounts.first { it.account.kind == AccountKind.BANK }.account.id, name = "", mask = "") },
            )
            EvaButton("Счёт", { editAccount = AccountState(AccountEntity(name = "", kind = AccountKind.BANK, packageName = banks.firstOrNull()?.packageName), null) }, icon = "add")
        }
    }

    editAccount?.let { a ->
        AccountDialog(a, banks, { editAccount = null }, { acc, balance -> vm.saveAccount(acc, balance); editAccount = null }, { vm.deleteAccount(a.account); editAccount = null })
    }
    editCard?.let { c ->
        CardDialog(c, money.accounts.map { it.account }.filter { it.kind == AccountKind.BANK }, { editCard = null }, { vm.saveCard(it); editCard = null }, { vm.deleteCard(c); editCard = null })
    }
}

/** Счёт: название, банк, номер счёта (по желанию) и остаток. */
@Composable
fun AccountDialog(state: AccountState, banks: List<SourceConfig>, onDismiss: () -> Unit, onSave: (AccountEntity, Long?) -> Unit, onDelete: () -> Unit) {
    val initial = state.account
    var name by remember { mutableStateOf(initial.name) }
    var iban by remember { mutableStateOf(initial.iban.orEmpty()) }
    var pkg by remember { mutableStateOf(if (initial.kind == AccountKind.CASH) null else initial.packageName) }
    var cash by remember { mutableStateOf(initial.kind == AccountKind.CASH) }
    var balance by remember { mutableStateOf("") }
    var icon by remember { mutableStateOf(initial.icon) }
    var confirmDelete by remember { mutableStateOf(false) }
    val entered = AmountParser.parseNumber(balance.trim())
    val balanceOk = balance.isBlank() || entered != null
    // Варианты «где лежат деньги»: подключённые банки, банк без уведомлений и наличные.
    val places = banks.map { it.packageName } + listOfNotNull(initial.packageName.takeIf { p -> p != null && banks.none { it.packageName == p } }) + listOf("", "cash")
    fun placeTitle(p: String) = when (p) {
        "" -> "Банк без уведомлений"
        "cash" -> "Наличные"
        else -> banks.firstOrNull { it.packageName == p }?.label ?: p
    }

    EvaDialog(
        if (initial.id == 0L) "Новый счёт" else "Счёт", onDismiss,
        actions = {
            if (initial.id != 0L) EvaButton("Удалить", { confirmDelete = true }, kind = Btn.Text, icon = "delete")
            EvaButton("Отмена", onDismiss, kind = Btn.Text)
            EvaButton("Сохранить", enabled = name.isNotBlank() && balanceOk, kind = Btn.Pri, onClick = {
                onSave(
                    initial.copy(
                        name = name.trim(), iban = iban.trim().ifEmpty { null },
                        kind = if (cash) AccountKind.CASH else AccountKind.BANK, packageName = if (cash) null else pkg, icon = icon,
                    ),
                    if (initial.id == 0L) entered ?: 0 else entered,
                )
            })
        },
    ) {
        EvaField("Название", name, { name = it }, placeholder = "Kaspi Gold")
        EvaSelect("Банк", if (cash) "cash" else pkg.orEmpty(), places, ::placeTitle) { cash = it == "cash"; pkg = it.takeIf { p -> p != "" && p != "cash" } }
        IconField(accountIcon(icon, if (cash) AccountKind.CASH else AccountKind.BANK, pkg), withApps = true) { icon = it }
        if (!cash) EvaField("Номер счёта (ИИК)", iban, { iban = it.uppercase().take(34) }, hint = "Нужен только для отчётов. Можно не заполнять")
        EvaField(
            "Сколько на нём сейчас, ₸", balance, { balance = it }, keyboard = KeyboardType.Decimal, bad = !balanceOk,
            placeholder = state.balanceMinor?.let { amountInput(it) },
            hint = if (initial.id == 0L) "С этой суммы приложение начнёт считать само" else "Пусто — оставить как есть. Новая сумма заменит расчёт: дальше считаем от неё",
        )
    }
    if (confirmDelete) {
        EvaConfirm(
            "Удалить «${initial.name}»?", "Операции останутся в ленте, но окажутся без счёта. Карты этого счёта удалятся.",
            confirm = "Удалить", dismiss = "Оставить", onConfirm = { confirmDelete = false; onDelete() }, onDismiss = { confirmDelete = false },
        )
    }
}

/** Карта: название, последние 4 цифры и счёт, с которого она списывает. */
@Composable
private fun CardDialog(initial: CardEntity, accounts: List<AccountEntity>, onDismiss: () -> Unit, onSave: (CardEntity) -> Unit, onDelete: () -> Unit) {
    var name by remember { mutableStateOf(initial.name) }
    var mask by remember { mutableStateOf(initial.mask) }
    var accountId by remember { mutableStateOf(initial.accountId) }

    EvaDialog(
        if (initial.id == 0L) "Новая карта" else "Карта", onDismiss,
        actions = {
            if (initial.id != 0L) EvaButton("Удалить", onDelete, kind = Btn.Text, icon = "delete")
            EvaButton("Отмена", onDismiss, kind = Btn.Text)
            EvaButton("Сохранить", enabled = name.isNotBlank() && mask.length == 4, kind = Btn.Pri, onClick = {
                onSave(initial.copy(name = name, mask = mask, accountId = accountId))
            })
        },
    ) {
        EvaField("Название", name, { name = it }, placeholder = "Kaspi Gold", hint = "Как банк подписывает уведомления по этой карте, если подписывает")
        EvaField(
            "Последние 4 цифры", mask, { v -> mask = v.filter { it.isDigit() }.take(4) }, keyboard = KeyboardType.Number,
            bad = mask.isNotEmpty() && mask.length != 4, hint = "По ним находятся оплаты через кошелёк",
        )
        EvaSelect("Счёт", accountId, accounts.map { it.id }, { id -> accounts.firstOrNull { it.id == id }?.name ?: "—" }) { accountId = it }
        Text("Прошлые операции с этой картой перейдут на выбранный счёт.", style = EvaType.Xs, color = Eva.Fg3)
    }
}
