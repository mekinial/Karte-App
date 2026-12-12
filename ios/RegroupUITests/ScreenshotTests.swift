import XCTest

/// Walks through the main iPhone screens with the practice meets and saves a screenshot of each.
/// GitHub's Mac build runs it and uploads the pictures, so the app can be checked without a Mac.
final class ScreenshotTests: XCTestCase {
    private var app: XCUIApplication!

    override func setUp() {
        continueAfterFailure = true // keep taking pictures even if one step goes wrong
        app = XCUIApplication()
        app.launchEnvironment["REGROUP_PRACTICE_ONLY"] = "1"
        // Answers "Allow" to location or notification prompts if they appear.
        addUIInterruptionMonitor(withDescription: "Permission prompts") { alert in
            for label in ["Allow While Using App", "Allow Once", "Allow"] where alert.buttons[label].exists {
                alert.buttons[label].tap()
                return true
            }
            return false
        }
    }

    /// What a new driver sees the first time they open Karte.
    func testWelcomeScreen() {
        app.launchEnvironment["KARTE_SHOW_WELCOME"] = "1"
        app.launch()
        _ = app.staticTexts["Drive together. Nobody lost."].waitForExistence(timeout: 5)
        snap("00 Welcome")
    }

    func testMainScreens() {
        app.launch()
        snap("01 Meet list")

        app.staticTexts["Sunrise run to Woodlands"].firstMatch.tap()
        sleep(1)
        snap("02 Meet page")
        app.swipeUp()
        snap("03 Meet page, lower")

        let start = app.buttons["Start convoy"].firstMatch
        if !start.isHittable { app.swipeUp() }
        start.tap()
        sleep(3)
        app.tap() // lets the permission monitor answer a prompt, if one is showing
        snap("04 Convoy, gathering")

        let setOff = app.buttons["Set off now"].firstMatch
        if setOff.waitForExistence(timeout: 3) {
            setOff.tap()
            sleep(8)
            snap("05 Convoy, driving")

            // In-app turn-by-turn (Ferrostar), from the simulator's location at Marina Bay.
            let navigate = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Navigate to'")).firstMatch
            if navigate.waitForExistence(timeout: 3) {
                navigate.tap()
                sleep(2)
                app.tap() // lets the permission monitor answer a prompt, if one is showing
                sleep(12)
                snap("06 Directions")
            }
            app.swipeUp()
            snap("07 Convoy, buttons")

            // Reporting police or a hazard: the four choices.
            let report = app.buttons.matching(NSPredicate(format: "label CONTAINS 'Report police'")).firstMatch
            if report.waitForExistence(timeout: 3) {
                report.tap()
                sleep(1)
                snap("07b Report choices")
            }

            // The end of the drive: the trip summary.
            let end = app.buttons["End convoy"].firstMatch
            if end.waitForExistence(timeout: 3) {
                end.tap()
                sleep(2)
                snap("08 End of drive")
            }
        }

        app.navigationBars.buttons.firstMatch.tap() // back to the meet page
        sleep(1)
        app.navigationBars.buttons.firstMatch.tap() // back to the list
        sleep(1)
        let newMeet = app.buttons["New meet"].firstMatch
        if newMeet.waitForExistence(timeout: 3) {
            newMeet.tap()
            sleep(1)
            snap("08 New meet")
        }
    }

    /// The same main screens in dark mode, to check contrast at night.
    func testDarkScreens() {
        app.launchEnvironment["REGROUP_DARK"] = "1"
        app.launch()
        snap("D1 Meet list, dark")
        app.staticTexts["Sunrise run to Woodlands"].firstMatch.tap()
        sleep(1)
        snap("D2 Meet page, dark")
        app.swipeUp()
        snap("D3 Meet page lower, dark")
        let start = app.buttons["Start convoy"].firstMatch
        if start.waitForExistence(timeout: 3) {
            start.tap()
            sleep(3)
            app.tap() // lets the permission monitor answer a prompt, if one is showing
            snap("D4 Convoy, dark")
            app.navigationBars.buttons.firstMatch.tap() // back to the meet page
            sleep(1)
        }
        app.navigationBars.buttons.firstMatch.tap() // back to the list
        sleep(1)
        let newMeet = app.buttons["New meet"].firstMatch
        if newMeet.waitForExistence(timeout: 3) {
            newMeet.tap()
            sleep(1)
            snap("D5 New meet, dark")
        }
    }

    /// The main screens with the phone sideways, as in many car mounts.
    func testLandscapeScreens() {
        // Upright again afterwards even if this test fails, so the next test's screenshots aren't sideways.
        addTeardownBlock { XCUIDevice.shared.orientation = .portrait }
        app.launch()
        XCUIDevice.shared.orientation = .landscapeLeft
        sleep(2)
        snap("L1 Meet list, sideways")
        app.staticTexts["Sunrise run to Woodlands"].firstMatch.tap()
        sleep(1)
        snap("L2 Meet page, sideways")
        // Start the convoy upright, as the portrait test does (tapping it sideways didn't open the
        // convoy on the test phone), then turn sideways again, like clipping the phone into a mount.
        XCUIDevice.shared.orientation = .portrait
        sleep(1)
        let start = app.buttons["Start convoy"].firstMatch
        if start.waitForExistence(timeout: 3) {
            start.tap()
            sleep(3)
            app.tap() // lets the permission monitor answer a prompt, if one is showing
            XCUIDevice.shared.orientation = .landscapeLeft
            sleep(2)
            snap("L3 Convoy gathering, sideways")
            let setOff = app.buttons["Set off now"].firstMatch
            if setOff.waitForExistence(timeout: 3) {
                setOff.tap()
                sleep(3)
                snap("L4 Convoy driving, sideways")
            }
        }
        XCUIDevice.shared.orientation = .portrait
    }

    private func snap(_ name: String) {
        let shot = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        shot.name = name
        shot.lifetime = .keepAlways
        add(shot)
    }
}
