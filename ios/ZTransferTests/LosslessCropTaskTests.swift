import XCTest
@testable import ZTransfer

final class LosslessCropTaskTests: XCTestCase {
    func testTaskCapturesFileAndAlignedRecipe() {
        let source = JpegCropSource(width: 4000, height: 3000, mcuWidth: 16, mcuHeight: 16, orientation: 1)
        let recipe = JpegCropRecipe(source: source, rect: .init(left: 16, top: 32, right: 2016, bottom: 1536))
        let task = LosslessCropTask(fileID: 42, recipe: recipe)
        XCTAssertEqual(task.fileID, 42)
        XCTAssertEqual(task.source, recipe.source)
        XCTAssertEqual(task.rect, recipe.rect)
    }
}
