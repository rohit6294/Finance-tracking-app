package com.guptafinance.app.data.seed

import com.guptafinance.app.data.entity.AccountEntity
import com.guptafinance.app.data.entity.CategoryEntity
import com.guptafinance.app.domain.model.AccountType
import com.guptafinance.app.domain.model.CategoryKind

/**
 * First-run content, so the app is usable immediately instead of presenting an
 * empty shell that has to be configured before a single expense can be recorded.
 *
 * Everything here is ordinary user data once seeded — every category can be
 * renamed, recoloured, archived or deleted. Nothing in the code depends on a
 * specific seeded row existing.
 */
object DefaultData {

    // A spread of distinguishable hues. Categories a user compares side by side in
    // the donut chart (food vs groceries, rent vs bills) get separated hues rather
    // than neighbouring shades, so the chart stays readable at a glance.
    private const val RED = 0xFFE53935L
    private const val PINK = 0xFFD81B60L
    private const val PURPLE = 0xFF8E24AAL
    private const val DEEP_PURPLE = 0xFF5E35B1L
    private const val INDIGO = 0xFF3949ABL
    private const val BLUE = 0xFF1E88E5L
    private const val LIGHT_BLUE = 0xFF039BE5L
    private const val CYAN = 0xFF00ACC1L
    private const val TEAL = 0xFF00897BL
    private const val GREEN = 0xFF43A047L
    private const val LIGHT_GREEN = 0xFF7CB342L
    private const val LIME = 0xFFC0CA33L
    private const val YELLOW = 0xFFFDD835L
    private const val AMBER = 0xFFFFB300L
    private const val ORANGE = 0xFFFB8C00L
    private const val DEEP_ORANGE = 0xFFF4511EL
    private const val BROWN = 0xFF6D4C41L
    private const val GREY = 0xFF757575L
    private const val BLUE_GREY = 0xFF546E7AL

    fun categories(): List<CategoryEntity> {
        var order = 0
        fun cat(name: String, emoji: String, color: Long, kind: CategoryKind) =
            CategoryEntity(
                name = name,
                emoji = emoji,
                colorArgb = color,
                kind = kind,
                sortOrder = order++,
            )

        val expenses = listOf(
            cat("Food & Dining", "🍔", DEEP_ORANGE, CategoryKind.EXPENSE),
            cat("Groceries", "🛒", LIGHT_GREEN, CategoryKind.EXPENSE),
            cat("Cab & Transport", "🚕", AMBER, CategoryKind.EXPENSE),
            cat("Fuel", "⛽", BROWN, CategoryKind.EXPENSE),
            cat("Rent", "🏠", INDIGO, CategoryKind.EXPENSE),
            cat("Electricity", "💡", YELLOW, CategoryKind.EXPENSE),
            cat("Water", "🚰", LIGHT_BLUE, CategoryKind.EXPENSE),
            cat("Gas", "🔥", DEEP_ORANGE, CategoryKind.EXPENSE),
            cat("Mobile & Internet", "📱", CYAN, CategoryKind.EXPENSE),
            cat("Subscriptions", "📺", PURPLE, CategoryKind.EXPENSE),
            cat("Society Maintenance", "🏢", BLUE_GREY, CategoryKind.EXPENSE),
            cat("Shopping", "👕", PINK, CategoryKind.EXPENSE),
            cat("Gadgets & Electronics", "💻", BLUE, CategoryKind.EXPENSE),
            cat("Entertainment", "🎬", DEEP_PURPLE, CategoryKind.EXPENSE),
            cat("Medical & Pharmacy", "💊", RED, CategoryKind.EXPENSE),
            cat("Insurance Premium", "🛡️", TEAL, CategoryKind.EXPENSE),
            cat("Education & Courses", "📚", INDIGO, CategoryKind.EXPENSE),
            cat("Gym & Fitness", "🏋️", LIME, CategoryKind.EXPENSE),
            cat("Personal Care", "💇", PINK, CategoryKind.EXPENSE),
            cat("Household Help", "🧹", BROWN, CategoryKind.EXPENSE),
            cat("Repairs & Servicing", "🔧", GREY, CategoryKind.EXPENSE),
            cat("Gifts & Festivals", "🎁", RED, CategoryKind.EXPENSE),
            cat("Donation & Charity", "🤲", GREEN, CategoryKind.EXPENSE),
            cat("Travel & Hotels", "✈️", LIGHT_BLUE, CategoryKind.EXPENSE),
            cat("Bank Charges & Fees", "🏦", BLUE_GREY, CategoryKind.EXPENSE),
            cat("Taxes", "🧾", GREY, CategoryKind.EXPENSE),
            cat("Loan EMI", "🏧", DEEP_ORANGE, CategoryKind.EXPENSE),
            cat("Credit Card Payment", "💳", INDIGO, CategoryKind.EXPENSE),
            cat("Pets", "🐕", AMBER, CategoryKind.EXPENSE),
            cat("Cash Withdrawal", "💵", GREEN, CategoryKind.EXPENSE),
            cat("Miscellaneous", "📦", GREY, CategoryKind.EXPENSE),
        )

        val income = listOf(
            cat("Salary", "💰", GREEN, CategoryKind.INCOME),
            cat("Freelance / Business", "💼", TEAL, CategoryKind.INCOME),
            cat("Interest Earned", "🏦", LIGHT_GREEN, CategoryKind.INCOME),
            cat("Dividend", "📈", CYAN, CategoryKind.INCOME),
            cat("Rental Income", "🏘️", INDIGO, CategoryKind.INCOME),
            cat("Cashback & Rewards", "🎉", AMBER, CategoryKind.INCOME),
            cat("Refunds", "↩️", BLUE, CategoryKind.INCOME),
            cat("Gift Received", "🎀", PINK, CategoryKind.INCOME),
            cat("Bonus", "🌟", YELLOW, CategoryKind.INCOME),
            cat("Other Income", "➕", GREY, CategoryKind.INCOME),
        )

        val investments = listOf(
            cat("Mutual Funds / SIP", "📊", BLUE, CategoryKind.INVESTMENT),
            cat("Stocks & Shares", "📈", GREEN, CategoryKind.INVESTMENT),
            cat("Gold", "🥇", AMBER, CategoryKind.INVESTMENT),
            cat("Silver", "🥈", BLUE_GREY, CategoryKind.INVESTMENT),
            cat("Digital Gold", "🪙", YELLOW, CategoryKind.INVESTMENT),
            cat("Fixed Deposit", "🔒", INDIGO, CategoryKind.INVESTMENT),
            cat("Recurring Deposit", "🔁", TEAL, CategoryKind.INVESTMENT),
            cat("PPF", "🏛️", DEEP_PURPLE, CategoryKind.INVESTMENT),
            cat("Sukanya Samriddhi", "👧", PINK, CategoryKind.INVESTMENT),
            cat("NPS", "👴", BROWN, CategoryKind.INVESTMENT),
            cat("EPF", "🧾", GREY, CategoryKind.INVESTMENT),
            cat("Crypto", "₿", ORANGE, CategoryKind.INVESTMENT),
            cat("Real Estate", "🏡", LIGHT_GREEN, CategoryKind.INVESTMENT),
            cat("Chit Fund", "👥", CYAN, CategoryKind.INVESTMENT),
            cat("Bonds", "📜", PURPLE, CategoryKind.INVESTMENT),
            cat("Lending for Interest", "🤝", LIME, CategoryKind.INVESTMENT),
        )

        return expenses + income + investments
    }

    /**
     * Cash always exists because cash spending is the one thing no SMS will ever
     * report, making it the category most likely to be entered by hand.
     *
     * The bank rows are placeholders with the sender IDs pre-filled for the banks
     * the user named, so SMS routing works before they configure anything. The
     * last-4 digits are left null until the first message from that bank arrives.
     */
    fun accounts(): List<AccountEntity> = listOf(
        AccountEntity(name = "Cash", type = AccountType.CASH, sortOrder = 0),
        AccountEntity(
            name = "HDFC Bank",
            type = AccountType.BANK,
            smsSenderIds = "HDFCBK,HDFCBN",
            sortOrder = 1,
        ),
        AccountEntity(
            name = "SBI",
            type = AccountType.BANK,
            smsSenderIds = "SBIINB,SBIUPI,SBI,ATMSBI",
            sortOrder = 2,
        ),
        AccountEntity(
            name = "ICICI Bank",
            type = AccountType.BANK,
            smsSenderIds = "ICICIB,ICICIT",
            sortOrder = 3,
        ),
        AccountEntity(
            name = "Axis Bank",
            type = AccountType.BANK,
            smsSenderIds = "AXISBK,AXISB",
            sortOrder = 4,
        ),
        AccountEntity(
            name = "Kotak Bank",
            type = AccountType.BANK,
            smsSenderIds = "KOTAKB,KOTAK",
            sortOrder = 5,
        ),
        AccountEntity(name = "Credit Card", type = AccountType.CARD, sortOrder = 6),
    )

    /** Category names the parser maps merchant keywords onto. */
    object CategoryNames {
        const val FOOD = "Food & Dining"
        const val GROCERIES = "Groceries"
        const val TRANSPORT = "Cab & Transport"
        const val FUEL = "Fuel"
        const val MOBILE = "Mobile & Internet"
        const val SHOPPING = "Shopping"
        const val ENTERTAINMENT = "Entertainment"
        const val SUBSCRIPTIONS = "Subscriptions"
        const val MEDICAL = "Medical & Pharmacy"
        const val CASH_WITHDRAWAL = "Cash Withdrawal"
        const val SALARY = "Salary"
        const val MISC = "Miscellaneous"
        const val ELECTRICITY = "Electricity"
        const val TRAVEL = "Travel & Hotels"
        const val MUTUAL_FUNDS = "Mutual Funds / SIP"
        const val BANK_CHARGES = "Bank Charges & Fees"
        const val CREDIT_CARD_PAYMENT = "Credit Card Payment"
    }
}
