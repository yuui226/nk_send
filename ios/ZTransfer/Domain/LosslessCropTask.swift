struct LosslessCropTask: Equatable, Sendable {
    let fileID: UInt32
    let source: JpegCropSource
    let rect: CropRect
    init(fileID: UInt32, recipe: JpegCropRecipe) {
        recipe.source.validate(recipe.rect)
        self.fileID = fileID
        self.source = recipe.source
        self.rect = recipe.rect
    }
}
