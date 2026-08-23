package com.guptafinance.app.data

import androidx.room.TypeConverter
import com.guptafinance.app.domain.model.AccountType
import com.guptafinance.app.domain.model.AliasKind
import com.guptafinance.app.domain.model.Cadence
import com.guptafinance.app.domain.model.CategoryKind
import com.guptafinance.app.domain.model.ParseStatus
import com.guptafinance.app.domain.model.RuleMatchType
import com.guptafinance.app.domain.model.SourceKind
import com.guptafinance.app.domain.model.SplitMode
import com.guptafinance.app.domain.model.TxnStatus
import com.guptafinance.app.domain.model.TxnType

/**
 * Enums are stored by [Enum.name] rather than ordinal.
 *
 * Ordinals would silently corrupt every existing row the moment a new value is
 * inserted in the middle of an enum declaration — names survive reordering. The
 * cost is a few bytes per row, which is irrelevant here.
 *
 * Converters are written out explicitly rather than relying on Room's implicit
 * enum handling, so behaviour is identical across Room versions.
 */
class Converters {

    @TypeConverter fun txnTypeToString(value: TxnType?): String? = value?.name

    @TypeConverter fun stringToTxnType(value: String?): TxnType? =
        value?.let { runCatching { TxnType.valueOf(it) }.getOrNull() }

    @TypeConverter fun txnStatusToString(value: TxnStatus?): String? = value?.name

    @TypeConverter fun stringToTxnStatus(value: String?): TxnStatus? =
        value?.let { runCatching { TxnStatus.valueOf(it) }.getOrNull() }

    @TypeConverter fun sourceKindToString(value: SourceKind?): String? = value?.name

    @TypeConverter fun stringToSourceKind(value: String?): SourceKind? =
        value?.let { runCatching { SourceKind.valueOf(it) }.getOrNull() }

    @TypeConverter fun categoryKindToString(value: CategoryKind?): String? = value?.name

    @TypeConverter fun stringToCategoryKind(value: String?): CategoryKind? =
        value?.let { runCatching { CategoryKind.valueOf(it) }.getOrNull() }

    @TypeConverter fun accountTypeToString(value: AccountType?): String? = value?.name

    @TypeConverter fun stringToAccountType(value: String?): AccountType? =
        value?.let { runCatching { AccountType.valueOf(it) }.getOrNull() }

    @TypeConverter fun ruleMatchTypeToString(value: RuleMatchType?): String? = value?.name

    @TypeConverter fun stringToRuleMatchType(value: String?): RuleMatchType? =
        value?.let { runCatching { RuleMatchType.valueOf(it) }.getOrNull() }

    @TypeConverter fun aliasKindToString(value: AliasKind?): String? = value?.name

    @TypeConverter fun stringToAliasKind(value: String?): AliasKind? =
        value?.let { runCatching { AliasKind.valueOf(it) }.getOrNull() }

    @TypeConverter fun cadenceToString(value: Cadence?): String? = value?.name

    @TypeConverter fun stringToCadence(value: String?): Cadence? =
        value?.let { runCatching { Cadence.valueOf(it) }.getOrNull() }

    @TypeConverter fun splitModeToString(value: SplitMode?): String? = value?.name

    @TypeConverter fun stringToSplitMode(value: String?): SplitMode? =
        value?.let { runCatching { SplitMode.valueOf(it) }.getOrNull() }

    @TypeConverter fun parseStatusToString(value: ParseStatus?): String? = value?.name

    @TypeConverter fun stringToParseStatus(value: String?): ParseStatus? =
        value?.let { runCatching { ParseStatus.valueOf(it) }.getOrNull() }
}
