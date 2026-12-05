package io.github.tiper.vigil.feature.cameras.list

import io.github.tiper.vigil.domain.model.GridLayout
import io.github.tiper.vigil.feature.cameras.resources.Res
import io.github.tiper.vigil.feature.cameras.resources.layout_auto
import io.github.tiper.vigil.feature.cameras.resources.layout_four
import io.github.tiper.vigil.feature.cameras.resources.layout_one
import io.github.tiper.vigil.feature.cameras.resources.layout_three
import io.github.tiper.vigil.feature.cameras.resources.layout_two
import org.jetbrains.compose.resources.StringResource

internal val GridLayout.label: StringResource
    get() = when (this) {
        GridLayout.Auto -> Res.string.layout_auto
        GridLayout.One -> Res.string.layout_one
        GridLayout.TwoByTwo -> Res.string.layout_two
        GridLayout.ThreeByThree -> Res.string.layout_three
        GridLayout.FourByFour -> Res.string.layout_four
    }
