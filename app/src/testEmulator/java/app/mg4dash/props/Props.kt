package app.mg4dash.props

import io.kotest.property.PropTestConfig
import io.kotest.property.PropertyTesting

/** Shared settings for the property tests: a fixed seed per run, printed on failure by kotest. */
object Props {
    const val CASES = 10_000
    fun config(iterations: Int = CASES) = PropTestConfig(iterations = iterations)
    init { PropertyTesting.defaultIterationCount = CASES }
}
